package yongol.app

import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
fun YongolApp() {
    val c=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var paired by remember { mutableStateOf(c.prefs().getBoolean("paired",false)) }
    var pending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var active by remember { mutableStateOf(emptySet<Source>()) }
    var choice by remember { mutableStateOf<Source?>(null) }
    fun refresh() { active=Source.values().filter { it.allowed(c) }.toSet() }
    fun enable(s:Source) {
        val since=if(s.uri==null) 0L else MediaStore.getGeneration(c,"external_primary")
        c.prefs().edit().putLong(s.name,since).apply()
        refresh()
        Spool.setup(c)
        note="수집을 시작했습니다."
    }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val s=choice
        if(ok && s!=null && c.checkSelfPermission(s.permission)==0 && c.prefs().getBoolean("paired",false)) enable(s)
        else note="권한 거부 · 수집 안 함"
        choice=null
    }
    LaunchedEffect(Unit) {
        pending=withContext(Dispatchers.IO) { !paired && BearerVault(c).load()!=null }
        Spool.setup(c)
        while(isActive) {
            refresh()
            status=withContext(Dispatchers.IO) {
                Queue(c).use { "전송 대기 ${it.count(0)}    완료 ${it.count(1)}" }+
                    (if(c.prefs().getBoolean("retry",false)) "    재시도 대기" else "")+
                    (if(c.prefs().getBoolean("held",false)) "    인증 또는 대상 변경으로 보류" else "")+
                    (if(c.prefs().getBoolean("invalid",false)) "    크기 확인 필요" else "")
            }
            delay(1200)
        }
    }
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(22.dp).verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text("통문",style=MaterialTheme.typography.headlineLarge)
                Text(ORIGIN)
                if(android.os.Build.VERSION.SDK_INT<33) { Text("Android 13 이상이 필요합니다.");return@Column }
                if(!paired) {
                    Button(enabled=!busy,onClick={
                        busy=true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    if(BearerVault(c).load()==null) {
                                        Transport().authorize(c) { code,url ->
                                            scope.launch { note="확인 코드  $code"; link=url }
                                        }
                                    }
                                    Transport(requireNotNull(BearerVault(c).load())).verifyDevice()
                                }
                                paired=true
                                c.prefs().edit().putBoolean("paired",true).apply()
                                Spool.setup(c)
                                note="연결했습니다."
                            } catch(e:Exception) {
                                pending=withContext(Dispatchers.IO) { BearerVault(c).load()!=null }
                                note=if(pending) "기기 등록을 확인하지 못했습니다. 승인과 통신 상태를 확인하세요." else "연결 실패 · 다시 시도하세요."
                            }
                            finally { busy=false; link="" }
                        }
                    }) { Text(if(pending) "기기 등록 재확인" else "통문 연결") }
                    if(pending && !busy) TextButton(onClick={
                        BearerVault(c).clear()
                        pending=false
                        note="기기에서 승인 키를 지웠습니다."
                    }) { Text("기기에서 키 지우기") }
                    if(link.isNotEmpty()) Button(onClick={
                        c.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("브라우저로 승인") }
                } else {
                    Text("선택한 항목만 백그라운드에서 수집해 통문으로 보냅니다. 사진은 ${Source.PHOTO.recipient(c).ifBlank { "대상 미설정" }}, 녹음 파일과 문자 본문·발신번호는 ${Source.CALL.recipient(c).ifBlank { "대상 미설정" }}에 전달합니다. 대상 미설정 시 전송을 보류합니다. 끄면 대기 자료도 전송을 멈춥니다.")
                    Source.values().forEach { s ->
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                            verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                            Text(s.title)
                            Switch(s in active,onCheckedChange={ on ->
                                if(on) {
                                    choice=s
                                    request.launch(s.permission)
                                } else {
                                    c.prefs().edit().remove(s.name).apply()
                                    refresh()
                                    Spool.setup(c)
                                    note="수집을 중단했습니다."
                                }
                            })
                        }
                    }
                    Text(status)
                    Button(onClick={ Spool.kick(c) }) { Text("다시 확인") }
                    TextButton(onClick={
                        c.prefs().edit().clear().commit()
                        BearerVault(c).clear()
                        Spool.setup(c)
                        paired=false
                        pending=false
                        note="연결 해제 · 대기 자료는 기기에 남아 있습니다."
                    }) { Text("연결 해제") }
                }
                Text(note)
            }
        }
    }
}
