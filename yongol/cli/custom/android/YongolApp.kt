package yongol.app

import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

private val ink = Color(0xff171717)
private val body = Color(0xff454545)
private val rule = Color(0xffcccccc)
private val warning = Color(0xff852111)
private val palette = lightColorScheme(
    primary = ink, onPrimary = Color.White, background = Color.White, onBackground = ink,
    surface = Color.White, onSurface = ink, outline = ink, error = warning
)
private val corner = RoundedCornerShape(5.dp)

@Composable
private fun Brand(large: Boolean) {
    val mark: @Composable () -> Unit = {
        Image(
            painterResource(R.drawable.tongmun_pine), null,
            if (large) Modifier.widthIn(max = 244.dp).fillMaxWidth().aspectRatio(1f)
            else Modifier.size(64.dp)
        )
        Text("통문", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
            fontSize = if (large) 32.sp else 22.sp, letterSpacing = 2.sp,
            lineHeight = if (large) 44.sp else 32.sp)
    }
    if (large) Column(horizontalAlignment = Alignment.CenterHorizontally) { mark() }
    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { mark() }
    Text(ORIGIN, fontSize = 14.sp, color = body, textAlign = TextAlign.Center)
}

@Composable
private fun Action(label: String, enabled: Boolean = true, primary: Boolean = false, onClick: () -> Unit) {
    val size = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    val text: @Composable RowScope.() -> Unit = {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
    if (primary) Button(onClick, size, enabled = enabled, shape = corner, content = text)
    else OutlinedButton(onClick, size, enabled = enabled, shape = corner,
        border = BorderStroke(1.dp, if (enabled) ink else rule), content = text)
}

@Composable
private fun Heading(text: String) {
    Text(text, Modifier.fillMaxWidth().semantics { heading() }, fontSize = 22.sp,
        fontWeight = FontWeight.Bold, lineHeight = 32.sp)
}

@Composable
private fun Detail(text: String, alert: Boolean = false) {
    Text(text, Modifier.fillMaxWidth(), fontSize = 14.sp, lineHeight = 21.sp,
        color = if (alert) warning else body)
}

@Composable
private fun SourceRow(source: Source, checked: Boolean, change: (Boolean) -> Unit) {
    val c = LocalContext.current
    val recipient = remember(c, source) { source.recipient(c) }
    val scope = when (source) {
        Source.PHOTO -> "새로 찍은 사진"
        Source.CALL -> "새 통화 녹음"
        Source.SMS -> "모든 새 문자 발신번호와 본문"
    }
    HorizontalDivider(color = rule)
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch,
        onValueChange = change).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(source.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Detail(if (recipient.isBlank()) "$scope · 대상 미설정" else "$scope →\u00a0$recipient")
        }
        Switch(checked, onCheckedChange = null, modifier = Modifier.heightIn(min = 48.dp),
            colors = SwitchDefaults.colors(checkedTrackColor = ink, checkedThumbColor = Color.White,
                uncheckedThumbColor = body, uncheckedTrackColor = Color.White, uncheckedBorderColor = body))
    }
}

private data class Delivery(val waiting: Int, val sent: Int, val retry: Boolean,
    val held: Boolean, val invalid: Boolean)

@Composable
private fun DeliverySummary(status: Delivery?) {
    Heading("전송 현황")
    Spacer(Modifier.height(8.dp))
    if (status == null) {
        Detail("전송 기록을 확인하고 있습니다.")
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((label, count) in listOf("대기" to status.waiting, "완료" to status.sent)) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Detail(label)
                Text("$count", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, lineHeight = 32.sp)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Detail("완료는 통문이 접수한 건수입니다.")
    if (status.retry) Detail("전송을 다시 시도할 예정입니다.")
    if (status.held) Detail("전송 보류 · 인증 또는 수신 대상을 확인하세요.", true)
    if (status.invalid) Detail("전송할 파일의 크기를 확인하세요.", true)
}

@Composable
fun YongolApp() {
    val screen = LocalContext.current
    val c = screen.applicationContext
    val scope=rememberCoroutineScope()
    var alert by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var paired by remember { mutableStateOf(c.prefs().getBoolean("paired",false)) }
    var pending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Delivery?>(null) }
    var active by remember { mutableStateOf(emptySet<Source>()) }
    var choice by remember { mutableStateOf<Source?>(null) }
    fun refresh() { active=Source.values().filter { it.allowed(c) }.toSet() }
    fun enable(s:Source) {
        val since=if(s.uri==null) 0L else MediaStore.getGeneration(c,"external_primary")
        c.prefs().edit().putLong(s.name,since).apply()
        refresh()
        Spool.setup(c)
        alert=false
        note="수집을 시작했습니다."
    }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val s=choice
        if(ok && s!=null && c.checkSelfPermission(s.permission)==0 && c.prefs().getBoolean("paired",false)) enable(s)
        else { alert=true; note="권한을 허용하지 않아 수집하지 않습니다." }
        choice=null
    }
    LaunchedEffect(Unit) {
        pending=withContext(Dispatchers.IO) { !paired && BearerVault(c).load()!=null }
        Spool.setup(c)
        while(isActive) {
            refresh()
            status=withContext(Dispatchers.IO) {
                val prefs = c.prefs()
                Queue(c).use { Delivery(it.count(0), it.count(1), prefs.getBoolean("retry", false),
                    prefs.getBoolean("held", false), prefs.getBoolean("invalid", false)) }
            }
            delay(1200)
        }
    }
    var approvalCode by remember { mutableStateOf("") }
    var reconnecting by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    fun openApproval() {
        if (!busy || link.isEmpty()) return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link).buildUpon().fragment("phoneman").build())
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .putExtras(android.os.Bundle().apply {
                // Support Custom Tabs when available. Otherwise use the ordinary HTTPS handler.
                putBinder("android.support.customtabs.extra.SESSION", null)
            })
        try {
            screen.startActivity(intent)
            note = ""
            alert = false
        } catch (_: android.content.ActivityNotFoundException) {
            note = "브라우저를 찾을 수 없습니다. 다른 기기에서 코드를 확인하세요."
            alert = true
            expanded = true
        } catch (_: SecurityException) {
            note = "브라우저를 열 수 없습니다. 다른 기기에서 코드를 확인하세요."
            alert = true
            expanded = true
        }
    }
    fun pair() {
        if (busy) return
        expanded = false
        busy = true
        alert = false
        note = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (BearerVault(c).load() == null) {
                        Transport().authorize(c, recovering = { lost ->
                            scope.launch { reconnecting = lost }
                        }) { code, url ->
                            withContext(Dispatchers.Main) {
                                approvalCode = code
                                link = url
                                openApproval()
                            }
                        }
                    }
                    Transport(requireNotNull(BearerVault(c).load())).verifyDevice()
                }
                paired = true
                c.prefs().edit().putBoolean("paired", true).apply()
                Spool.setup(c)
                note = "연결했습니다."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pending = withContext(Dispatchers.IO) { BearerVault(c).load() != null }
                alert = true
                note = when (e) {
                    is PairingFailure -> e.description
                    is java.net.UnknownHostException -> "통문 주소를 찾을 수 없습니다. 인터넷 연결을 확인하세요."
                    is javax.net.ssl.SSLException -> "보안 연결을 확인하지 못했습니다. 서버 인증서를 확인하세요."
                    is java.io.InterruptedIOException -> "응답 시간이 초과됐습니다. 다시 시도하세요."
                    is java.io.IOException -> "서버에 연결하지 못했습니다. 네트워크 상태를 확인하세요."
                    is org.json.JSONException, is java.time.format.DateTimeParseException ->
                        "통문 응답 형식을 확인할 수 없습니다."
                    else -> "기기 연결을 완료하지 못했습니다. 다시 시도하세요."
                }
            } finally {
                reconnecting = false
                busy = false
                link = ""
                approvalCode = ""
            }
        }
    }
    val supported = android.os.Build.VERSION.SDK_INT >= 33
    val landing = supported && !paired && !pending && link.isEmpty()
    MaterialTheme(colorScheme = palette) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = if (landing) 304.dp else 440.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Brand(landing)
                    Spacer(Modifier.height(24.dp))
                    if (note.isNotEmpty()) {
                        Text(note, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = if (alert) warning else body,
                            textAlign = TextAlign.Center, fontSize = 14.sp)
                        Spacer(Modifier.height(16.dp))
                    }
                    when {
                        !supported -> Detail("이 앱을 사용하려면 Android 13 이상이 필요합니다.", true)
                        paired -> {
                            Heading("수집 항목")
                            Spacer(Modifier.height(8.dp))
                            Detail("켠 항목만 백그라운드에서 전송합니다.\n대상이 없거나 항목을 끄면 전송을 보류합니다.")
                            Spacer(Modifier.height(16.dp))
                            Source.values().forEach { s ->
                                SourceRow(s, s in active) { on ->
                                    if (on) {
                                        choice = s
                                        request.launch(s.permission)
                                    } else {
                                        c.prefs().edit().remove(s.name).apply()
                                        refresh()
                                        Spool.setup(c)
                                        alert = false
                                        note = "수집을 중단했습니다."
                                    }
                                }
                            }
                            HorizontalDivider(color = rule)
                            Spacer(Modifier.height(24.dp))
                            DeliverySummary(status)
                            Spacer(Modifier.height(16.dp))
                            Action("다시 확인") { Spool.kick(c) }
                            TextButton(onClick = {
                                c.prefs().edit().clear().commit()
                                BearerVault(c).clear()
                                Spool.setup(c)
                                paired = false
                                pending = false
                                alert = false
                                note = "연결을 해제했습니다. 대기 자료는 기기에 남아 있습니다."
                            }, shape = corner) { Text("연결 해제") }
                        }
                        link.isNotEmpty() -> {
                            Text("기기 연결 승인", fontWeight = FontWeight.Bold, fontSize = 22.sp)
                            Spacer(Modifier.height(12.dp))
                            Text("브라우저에서 승인한 뒤 이 화면으로 돌아오세요.",
                                textAlign = TextAlign.Center, color = body)
                            Spacer(Modifier.height(16.dp))
                            if (reconnecting) {
                                Text("승인 상태를 다시 확인하고 있습니다.\n연결이 복구되면 같은 코드로 계속합니다.",
                                    textAlign = TextAlign.Center, color = body)
                                Spacer(Modifier.height(16.dp))
                            }
                            TextButton(onClick = { expanded = !expanded }, shape = corner) {
                                Text(if (expanded) "연결 도움말 닫기" else "코드 확인 · 브라우저 다시 열기")
                            }
                            if (expanded) {
                                Text("브라우저와 아래 코드가 같을 때만 승인하세요.",
                                    textAlign = TextAlign.Center, color = body)
                                Spacer(Modifier.height(12.dp))
                                SelectionContainer {
                                    Text(approvalCode, fontFamily = FontFamily.Monospace, fontSize = 24.sp,
                                        lineHeight = 36.sp, letterSpacing = 1.sp)
                                }
                                Spacer(Modifier.height(16.dp))
                                Action("브라우저 다시 열기", onClick = ::openApproval)
                            }
                        }
                        else -> {
                            val label = when {
                                busy -> "연결 확인 중…"
                                pending -> "기기 등록 재확인"
                                else -> "통문 연결"
                            }
                            Action(label, enabled = !busy, onClick = ::pair)
                            if (pending && !busy) TextButton(onClick = {
                                BearerVault(c).clear()
                                pending = false
                                alert = false
                                note = "기기에서 승인 키를 지웠습니다."
                            }, shape = corner) { Text("기기에서 키 지우기") }
                        }
                    }
                }
            }
        }
    }
}
