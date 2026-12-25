package yongol.app

import android.content.Context
import android.util.Base64
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
fun digest() = MessageDigest.getInstance("SHA-256")
private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).callTimeout(25, TimeUnit.SECONDS).build()

class Transport(private val key: String = "") {
    private fun http(id:String, data:JSONObject = JSONObject(), part:ByteArray? = null,
                     query:Map<String,String> = emptyMap()):JSONObject {
        val op = httpOperations.single { it.id == id }
        val url = originUrl.newBuilder().encodedPath(op.path)
        query.forEach { (name,v) -> url.addQueryParameter(name,v) }
        val body = part?.toRequestBody("application/octet-stream".toMediaType())
            ?: data.toString().toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url(url.build()).method(op.method,if(op.method=="GET") null else body)
        if (op.bearer) req.header("Authorization",bearerHeader(key))
        return client.newCall(req.build()).execute().use {
            check(it.isSuccessful)
            JSONObject(it.body?.source()?.let { src ->
                require(!src.request(65537)); src.readUtf8()
            }.orEmpty().ifBlank { "{}" })
        }
    }

    fun verifyDevice():Boolean {
        val identity=http("Whoami")
        check(identity.getString("name")=="phoneman" && identity.getString("actor_kind")=="tomun")
        return true
    }

    fun authorize(ctx:Context, show:(String,String)->Unit) {
        val token = "tmk1_"+Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) },
            Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)
        val start = http("StartLogin",JSONObject().put("name","phoneman")
            .put("key_hash",digest().digest(token.toByteArray()).hex())
            .put("publish",JSONArray(Source.values().map { it.topic })).put("subscribe",JSONArray()))
        val url = start.getString("verification_url")
        require(url.startsWith("$ORIGIN/") && !url.contains('\\'))
        show(start.getString("user_code"),url)
        val deadline = Instant.parse(start.getString("expires_at"))
        while(Instant.now().isBefore(deadline)) {
            Thread.sleep(start.getLong("interval").coerceIn(1L,30L)*1000)
            val answer = http("PollLogin",JSONObject().put("request_id",start.getString("request_id")))
            when(answer.getString("status")) {
                "pending" -> continue
                "approved" -> {
                    require(answer.getString("name")=="phoneman")
                    BearerVault(ctx).save(token)
                    return
                }
                else -> error("denied")
            }
        }
        error("expired")
    }

    fun upload(id:String,file:File,hash:String,allowed:()->Boolean):String {
        val size=file.length()
        val start=http("StartFile",JSONObject().put("message_id",id).put("size",size).put("sha256",hash))
        val ref=start.getString("file")
        require(Regex("tmf1_[A-Za-z0-9_-]{43}").matches(ref))
        if (start.getString("status") in listOf("ready","sent")) return ref
        require(start.getString("status")=="uploading")
        var offset=start.getLong("offset")
        require(offset in 0..size)
        file.inputStream().use { stream ->
            stream.channel.position(offset)
            val buf=ByteArray(1 shl 20)
            while(offset<size) {
                check(allowed() && !Thread.currentThread().isInterrupted)
                val len=stream.read(buf)
                check(len>0)
                val res=http("WriteFile",part=buf.copyOf(len),query=mapOf("offset" to "$offset","file" to ref))
                offset+=len
                check(res.getLong("offset")==offset && res.getString("file")==ref)
            }
        }
        check(allowed())
        http("CompleteFile",JSONObject().put("file",ref))
        return ref
    }

    fun publish(source:Source,destination:String,id:String,time:String,payload:JSONObject,allowed:()->Boolean) {
        val op=wsOperations.single { it.id=="Publish" }
        val frame=JSONObject().put("type",op.message).put("version",1).put("publisher","phoneman")
            .put("id",id).put("topic",source.topic).put("kind","report")
            .put("recipient",destination).put("subject",source.topic).put("occurred_at",time).put("payload",payload)
        val req=Request.Builder().url(originUrl.newBuilder().encodedPath(op.path).build())
            .header("Authorization",bearerHeader(key)).build()
        val latch=CountDownLatch(1)
        var accepted=false
        val ws=client.newWebSocket(req,object:WebSocketListener() {
            override fun onOpen(webSocket:WebSocket,response:Response) {
                if(!allowed() || !webSocket.send(frame.toString())) latch.countDown()
            }
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) { latch.countDown() }
            override fun onMessage(webSocket:WebSocket,text:String) {
                accepted=runCatching {
                    val ack=JSONObject(text)
                    ack.getString("type")=="accepted" && ack.getInt("version")==1 &&
                        ack.getString("publisher")=="phoneman" && ack.getString("id")==id
                }.getOrDefault(false)
                latch.countDown()
            }
        })
        try { check(latch.await(25,TimeUnit.SECONDS) && accepted) } finally { ws.cancel() }
    }
}
