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

// 화면에는 고정 문구와 HTTP 상태만 노출한다. 응답 본문과 요청 URL에는 승인 정보가 있다.
internal class PairingFailure(val description: String) : Exception()

private fun httpFailure(operation: String, status: Int): PairingFailure {
    val stage = when (operation) {
        "StartLogin" -> "기기 연결 요청"
        "PollLogin" -> "승인 상태 확인"
        "Whoami" -> "기기 등록 확인"
        else -> "전송"
    }
    val message = when (status) {
        401 -> "인증을 확인해 주세요."
        403 -> "접근이 거부됐습니다. 통문 관리자에게 문의하세요."
        404 -> if (operation == "PollLogin") "새 연결을 요청하세요." else "서버 경로를 확인해 주세요."
        429 -> "요청이 많습니다. 잠시 뒤 다시 시도하세요."
        in 500..599 -> "서버가 응답할 수 없습니다. 잠시 뒤 다시 시도하세요."
        else -> "서버가 요청을 처리하지 못했습니다."
    }
    return PairingFailure("$stage 실패 (HTTP $status)\n$message")
}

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
            if (!it.isSuccessful) throw httpFailure(id, it.code)
            JSONObject(it.body?.source()?.let { src ->
                require(!src.request(65537)); src.readUtf8()
            }.orEmpty().ifBlank { "{}" })
        }
    }

    fun verifyDevice():Boolean {
        val identity=http("Whoami")
        if (identity.optString("name") != "phoneman" || identity.optString("actor_kind") != "tomun")
            throw PairingFailure("통문 관리자가 이 기기를 책상토문으로 등록하면 다시 확인하세요.")
        return true
    }

    suspend fun authorize(ctx:Context, recovering:(Boolean)->Unit, show:suspend (String,String)->Unit) {
        val token = "tmk1_"+Base64.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) },
            Base64.NO_PADDING or Base64.NO_WRAP or Base64.URL_SAFE)
        val start = http("StartLogin",JSONObject().put("name","phoneman")
            .put("key_hash",digest().digest(token.toByteArray()).hex())
            .put("publish",JSONArray(Source.values().map { it.topic })).put("subscribe",JSONArray()))
        val url = start.getString("verification_url")
        val code = start.getString("user_code")
        val expected = originUrl.newBuilder().encodedPath("/v1/login")
            .query(null).addQueryParameter("user_code", code).build()
        if (code.isBlank() || expected.scheme != "https" || url != expected.toString())
            throw PairingFailure("승인 페이지 주소 또는 코드가 일치하지 않습니다.")
        val deadline = Instant.parse(start.getString("expires_at"))
        if (Instant.now().isBefore(deadline)) show(code, url)
        val interval = start.getLong("interval").coerceAtLeast(1)
        val poll = JSONObject().put("request_id", start.getString("request_id"))
        while (true) {
            val left = java.time.Duration.between(Instant.now(), deadline).toMillis()
            if (left <= 0) break
            kotlinx.coroutines.delay(minOf(TimeUnit.SECONDS.toMillis(interval), left))
            if (!Instant.now().isBefore(deadline)) break
            val answer = try {
                http("PollLogin", poll)
            } catch (e: java.io.IOException) {
                if (e is javax.net.ssl.SSLException || e is java.net.ProtocolException) throw e
                recovering(true)
                continue
            }
            recovering(false)
            when(answer.getString("status")) {
                "pending" -> continue
                "approved" -> {
                    require(answer.getString("name")=="phoneman")
                    BearerVault(ctx).save(token)
                    return
                }
                "denied" -> throw PairingFailure("기기 연결이 거절됐습니다.")
                "expired" -> throw PairingFailure("승인 시간이 지났습니다. 다시 연결하세요.")
                else -> throw PairingFailure("승인 상태를 확인할 수 없습니다.")
            }
        }
        throw PairingFailure("승인 시간이 지났습니다. 다시 연결하세요.")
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
