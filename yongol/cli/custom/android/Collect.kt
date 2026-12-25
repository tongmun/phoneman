package yongol.app

import android.content.*
import android.provider.MediaStore
import android.provider.Telephony
import android.database.sqlite.*
import android.app.job.*
import android.net.Uri
import java.io.File
import java.security.KeyStore
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.Future
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.*
import org.json.JSONObject

enum class Source(val title:String,val topic:String,val to:String,val permission:String,val uri:Uri?) {
    PHOTO("촬영 사진","phoneman.photo.created","phoneman.imageRecipient","android.permission.READ_MEDIA_IMAGES",MediaStore.Images.Media.EXTERNAL_CONTENT_URI),
    CALL("통화 녹음 파일","phoneman.recording.created","phoneman.talkRecipient","android.permission.READ_MEDIA_AUDIO",MediaStore.Audio.Media.EXTERNAL_CONTENT_URI),
    SMS("수신 문자","phoneman.sms.received","phoneman.talkRecipient","android.permission.RECEIVE_SMS",null);

    fun recipient(c:Context)=c.packageManager.getApplicationInfo(c.packageName,128).metaData?.getString(to)?.trim().orEmpty()
    fun allowed(c:Context)=c.prefs().contains(name) && c.checkSelfPermission(permission)==0
    fun matches(dir:String, owner:String?)=when(this) {
        PHOTO -> (dir.equals("DCIM/Camera/",true) || dir=="Pictures/") && owner in setOf("com.android.camera2","com.sec.android.app.camera","com.google.android.GoogleCamera","com.android.camera")
        CALL -> dir.lowercase() in setOf("recordings/call/","recordings/call recordings/","call/","recordings/calls/")
        SMS -> false
    }
}
fun Context.prefs()=getSharedPreferences("choices",Context.MODE_PRIVATE)
private val background=Executors.newSingleThreadExecutor()
private val incoming=Executors.newSingleThreadExecutor()

@Synchronized private fun cipher(input:ByteArray,seal:Boolean):ByteArray {
    val alias="phoneman.queue"
    val ks=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val key=ks.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
        require(seal)
        init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        generateKey()
    }
    val aes=Cipher.getInstance("AES/GCM/NoPadding")
    if(seal) {
        aes.init(Cipher.ENCRYPT_MODE,key)
        return aes.iv+aes.doFinal(input)
    }
    aes.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,input,0,12))
    return aes.doFinal(input,12,input.size-12)
}

class Queue(private val c:Context):SQLiteOpenHelper(c,"jobs",null,1) {
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE q(id TEXT PRIMARY KEY,src TEXT NOT NULL,stamp TEXT NOT NULL,data BLOB,hash TEXT,done INTEGER DEFAULT 0)")
    }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int)=Unit
    fun count(done:Int)=readableDatabase.rawQuery("SELECT count(*) FROM q WHERE done=?",arrayOf("$done")).use { it.moveToFirst();it.getInt(0) }
    private fun exists(id:String)=readableDatabase.rawQuery("SELECT 1 FROM q WHERE id=?",arrayOf(id)).use { it.moveToFirst() }
    private fun save(id:String,s:Source,stamp:Instant,obj:JSONObject,hash:String?=null) {
        val key=BearerVault(c).load() ?: return
        val scope=JSONObject().put("target",s.recipient(c)).put("body",obj)
            .put("identity",digest().digest(key.toByteArray()).hex())
        writableDatabase.execSQL("INSERT OR IGNORE INTO q(id,src,stamp,data,hash) VALUES(?,?,?,?,?)",
            arrayOf(id,s.name,stamp.toString(),cipher(scope.toString().toByteArray(),true),hash))
    }
    fun sms(i:Intent) {
        val messages=Telephony.Sms.Intents.getMessagesFromIntent(i)
        val first=messages.firstOrNull() ?: return
        val obj=JSONObject().put("sender",first.originatingAddress).put("text",messages.joinToString("") { it.messageBody.orEmpty() })
        val hash=digest()
        messages.forEach { hash.update(it.pdu) }
        if(Source.SMS.allowed(c)) save(hash.digest().hex(),Source.SMS,Instant.ofEpochMilli(first.timestampMillis),obj)
    }
    fun scan(s:Source) {
        if(!s.allowed(c)) return
        val uri=s.uri ?: return
        val from=c.prefs().getLong(s.name,Long.MAX_VALUE)
        val cols=arrayOf("_id","relative_path","_size","mime_type","generation_added","date_modified","volume_name","owner_package_name")
        val q=c.contentResolver.query(uri,cols,"is_pending=0 AND is_trashed=0 AND volume_name=? AND generation_added>?",
            arrayOf("external_primary","$from"),"generation_added ASC") ?: error("media")
        q.use {
            while(it.moveToNext()) {
                if(!s.allowed(c) || Thread.currentThread().isInterrupted) return
                if(!s.matches(it.getString(1) ?: continue,it.getString(7))) continue
                val whenAdded=c.prefs().getLong(s.name,Long.MAX_VALUE)
                if(it.getLong(4)<=whenAdded) continue
                val target=ContentUris.withAppendedId(uri,it.getLong(0))
                val size=it.getLong(2)
                val id=digest().digest("$target:${it.getLong(4)}".toByteArray()).hex()
                if(exists(id)) continue
                if(size<=0L || size>1073741824L) { c.prefs().edit().putBoolean("invalid",true).apply(); continue }
                val tmp=File(c.noBackupFilesDir,"staging")
                val hash=digest()
                val input=c.contentResolver.openInputStream(target) ?: error("missing")
                input.use { stream -> tmp.outputStream().use { out ->
                    val buf=ByteArray(65536)
                    while(true) {
                        val n=stream.read(buf)
                        if(n<0) break
                        check(out.channel.position()+n<=size && s.allowed(c))
                        hash.update(buf,0,n)
                        out.write(buf,0,n)
                    }
                }}
                check(tmp.length()==size)
                Thread.sleep(3000)
                val again=digest()
                c.contentResolver.openInputStream(target)!!.use { src ->
                    val buf=ByteArray(65536)
                    while(true) {
                        val n=src.read(buf)
                        if(n<0) break
                        again.update(buf,0,n)
                    }
                }
                val sum=hash.digest().hex()
                check(again.digest().hex()==sum && s.allowed(c))
                check(tmp.renameTo(File(c.noBackupFilesDir,id)))
                save(id,s,Instant.ofEpochSecond(it.getLong(5)),JSONObject().put("mime",it.getString(3)).put("size",size),sum)
            }
        }
    }
    fun send():Boolean {
        val token=BearerVault(c).load() ?: return false
        val api=Transport(token)
        val verified by lazy { api.verifyDevice() }
        var retry=false
        readableDatabase.rawQuery("SELECT id,src,stamp,data,hash FROM q WHERE done=0 ORDER BY rowid",null).use {
            while(it.moveToNext()) {
                val id=it.getString(0)
                val s=Source.valueOf(it.getString(1))
                val destination=s.recipient(c)
                if(destination.isBlank()) {
                    c.prefs().edit().putBoolean("held",true).apply()
                    continue
                }
                val allowed={ s.allowed(c) && c.prefs().getBoolean("paired",false) }
                if(!allowed()) continue
                if(Thread.currentThread().isInterrupted) return true
                try {
                    val scope=JSONObject(String(cipher(it.getBlob(3),false)))
                    if(scope.getString("identity")!=digest().digest(token.toByteArray()).hex() ||
                        scope.getString("target")!=destination) {
                        c.prefs().edit().putBoolean("held",true).apply()
                        continue
                    }
                    check(verified)
                    val payload=scope.getJSONObject("body")
                    val file=File(c.noBackupFilesDir,id)
                    if(!it.isNull(4)) payload.put("file_id",api.upload(id,file,it.getString(4),allowed))
                    api.publish(s,destination,id,it.getString(2),payload,allowed)
                    writableDatabase.execSQL("UPDATE q SET done=1,data=NULL WHERE id=?",arrayOf(id))
                    if(!it.isNull(4)) file.delete()
                } catch(e:InterruptedException) { throw e }
                  catch(e:Exception) { retry=true }
            }
        }
        return retry
    }
}

class SmsInbox:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        if(i.action!=Telephony.Sms.Intents.SMS_RECEIVED_ACTION || !Source.SMS.allowed(c)) return
        val result=goAsync()
        incoming.execute {
            try { Queue(c).use { it.sms(i) }; Spool.kick(c) }
            finally { result.finish() }
        }
    }
}
class Recover:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) { Spool.setup(c) }
}

class Spool:JobService() {
    companion object {
        private const val WATCH=10
        private const val PERIOD=11
        private const val NOW=12
        private const val SEND=13
        private fun job(c:Context,id:Int)=JobInfo.Builder(id,ComponentName(c,Spool::class.java))
        private fun Context.js()=getSystemService(JobScheduler::class.java)!!
        private fun arm(c:Context) {
            val watch=job(c,WATCH).setTriggerContentUpdateDelay(1000).setTriggerContentMaxDelay(8000)
            val urls=Source.values().filter { it.allowed(c) }.mapNotNull { it.uri }
            if(urls.isEmpty()) { c.js().cancel(WATCH); return }
            urls.forEach { watch.addTriggerContentUri(JobInfo.TriggerContentUri(it,1)) }
            c.js().schedule(watch.build())
        }
        fun setup(c:Context) {
            if(android.os.Build.VERSION.SDK_INT<33) return
            arm(c)
            if(Source.values().none { it.allowed(c) }) { c.js().cancel(PERIOD); return }
            if(c.js().getPendingJob(PERIOD)==null)
                c.js().schedule(job(c,PERIOD).setPersisted(true).setPeriodic(900000).build())
            kick(c)
        }
        fun kick(c:Context) {
            if(c.js().getPendingJob(NOW)==null)
                c.js().schedule(job(c,NOW).setMinimumLatency(500).build())
        }
        private fun send(c:Context) {
            if(c.js().getPendingJob(SEND)==null)
                c.js().schedule(job(c,SEND).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setBackoffCriteria(10000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
        }
    }
    private val runs=mutableMapOf<Int,Future<*>>()
    override fun onStartJob(p:JobParameters):Boolean {
        runs[p.jobId]=background.submit {
            var retry=false
            try {
                Queue(this).use { q ->
                    if(p.jobId==SEND) retry=q.send()
                    else {
                        for(source in Source.values()) {
                            runCatching { q.scan(source) }.onFailure { retry=true }
                        }
                        if(q.count(0)>0) send(this)
                    }
                }
            } catch(e:Exception) { retry=true }
            finally {
                if(p.jobId==SEND) prefs().edit().putBoolean("retry",retry).apply()
                jobFinished(p,retry && p.jobId!=WATCH && p.jobId!=PERIOD)
                if(p.jobId==WATCH) arm(this)
                if(retry && p.jobId!=SEND && p.jobId!=NOW) kick(this)
            }
        }
        return true
    }
    override fun onStopJob(p:JobParameters):Boolean {
        runs[p.jobId]?.cancel(true)
        return true
    }
}
