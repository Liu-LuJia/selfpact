package com.vera.selfpact

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.text.DateFormat
import java.util.Date

/** Source configuration lives outside of the timeline and keeps future API adapters isolated. */
@Composable
internal fun ReviewSourceSettings(a:AppearanceStore, navigation:NavigationSettings) {
    val uiContext=LocalContext.current
    val context=uiContext.applicationContext
    val store=remember{ReviewStore(context)}
    val sources=remember{ReviewSources(context,store)}
    val repo=remember{PactRepository.shared(context)}
    val scope=rememberCoroutineScope()
    var revision by remember{mutableIntStateOf(0)}
    var refreshing by remember{mutableStateOf(false)}
    var result by remember{mutableStateOf("")}
    val lifecycleOwner=LocalLifecycleOwner.current
    DisposableEffect(context,lifecycleOwner) {
        val handler=android.os.Handler(android.os.Looper.getMainLooper())
        val prefs=context.getSharedPreferences("daily_review",android.content.Context.MODE_PRIVATE)
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener{_,_->handler.post{revision++}}
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_RESUME)revision++}
        prefs.registerOnSharedPreferenceChangeListener(listener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
            lifecycleOwner.lifecycle.removeObserver(observer)
            handler.removeCallbacksAndMessages(null)
        }
    }
    val today=remember(revision){LocalDate.now()}
    val mode=remember(revision){store.planSourceMode()}
    val apiAvailable=remember(revision){TimeBricksApiDataSource.available(context)}
    val apiGranted=remember(revision){
        context.checkSelfPermission(TimeBricksIdentity.PERMISSION)==android.content.pm.PackageManager.PERMISSION_GRANTED ||
            context.checkUriPermission(Uri.parse("content://${TimeBricksIdentity.AUTHORITY}/v1/meta"),
                android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)==android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val apiV2Granted=remember(revision){
        context.checkSelfPermission(TimeBricksIdentity.PERMISSION)==android.content.pm.PackageManager.PERMISSION_GRANTED ||
            context.checkUriPermission(Uri.parse("content://${TimeBricksIdentity.AUTHORITY}/v2/meta"),
                android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)==android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    fun selectMode(selected:ReviewSourceMode) {
        store.setPlanSourceMode(selected)
        ReviewDailyScheduler.schedule(context)
        revision++
        result="读取方式已设为${selected.label}；点击立即读取测试连接。"
    }

    fun readNow(only:ReviewTrack?=null) {
            refreshing=true;scope.launch {
                try {
                    result=withContext(Dispatchers.IO) {
                        val lines=mutableListOf<String>()
                        for(track in ReviewTrack.entries.filter{store.configured(it)&&(only==null||it==only)}){
                            if(repo.reviewSettled(today.toString())) {lines+="${track.storageKey}：今日已结算，保持原快照";continue}
                            try {
                                val events=store.importDay(sources.forTrack(track),today)
                                lines+="${if(track==ReviewTrack.PLAN)"时间积木" else "爱时间"}：${events.size} 项 · ${store.sourceStatus(track,today)}"
                            }catch(e:Exception){lines+="${track.storageKey}：读取失败（${e.message}）"}
                        }
                        lines.joinToString("\n")
                    }
                    revision++
                }catch(e:Exception){result="读取失败：${e.message ?: "未知错误"}"}
                finally{refreshing=false}
            }
    }
    val apiAuthorization=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        if(response.resultCode==android.app.Activity.RESULT_OK) {
            store.setPlanSourceMode(ReviewSourceMode.API)
            ReviewDailyScheduler.schedule(context)
            revision++
            readNow()
        } else result="未获得时间积木授权，保留原快照；可稍后手动重试。"
    }

    fun choose(track:ReviewTrack,uri:Uri?) {
        if(uri==null)return
        try {
            context.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
            store.save(track.storageKey,uri.toString())
            ReviewDailyScheduler.schedule(context)
            revision++
            result="文件夹已授权。点击下方立即读取，或回到核对页刷新。"
        } catch(e:Exception) {result=e.message ?: "文件夹授权失败"}
    }
    val planPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){choose(ReviewTrack.PLAN,it)}
    val actualPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){choose(ReviewTrack.ACTUAL,it)}
    // Reading revision makes selection changes immediately recompute this preference.
    val interval=remember(revision){store.refreshMinutes()}
    val dailyMinute=remember(revision){store.dailyMinute()}
    fun setInterval(m:Int) {
        store.setRefreshMinutes(m)
        ReviewDailyScheduler.schedule(context)
        revision++
    }

    SoftCard(a) {
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
            .toggleable(value=navigation.showReview,role=Role.Checkbox,onValueChange=navigation::updateShowReview),
            verticalAlignment=Alignment.CenterVertically) {
            Text("显示核对页",Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge)
            Checkbox(checked=navigation.showReview,onCheckedChange=null)
        }
    }
    SoftCard(a) {
        Text("读取方式",style=MaterialTheme.typography.titleLarge)
        Text("时间积木",style=MaterialTheme.typography.bodyLarge)
        ReviewSourceMode.entries.forEach { option ->
            Row(Modifier.fillMaxWidth().selectable(selected=mode==option,enabled=!refreshing,
                role=Role.RadioButton,onClick={selectMode(option)}).padding(vertical=6.dp),
                verticalAlignment=Alignment.CenterVertically) {
                RadioButton(selected=mode==option,onClick=null,enabled=!refreshing)
                Text(option.label,Modifier.padding(start=8.dp))
            }
        }
        Text("当前设置：${mode.label}")
        if(mode==ReviewSourceMode.API) {
            Muted("优先直接读取时间积木。失败时按原规则尝试已选备份，不合并同源事件；过旧且内容不同的备份不覆盖快照。")
            Text(when {
                !apiAvailable->"连接状态：未发现支持本地 API 的时间积木"
                !apiGranted->"授权状态：需要授权或授权已失效"
                !apiV2Granted->"授权状态：基础读取已授权；跨日读取可能需要重新授权"
                else->"授权状态：具备读取权限；连接结果见最近一次读取"
            })
            TextButton(enabled=!refreshing&&apiAvailable,onClick={
                try {apiAuthorization.launch(TimeBricksApiDataSource.authorizationIntent())}
                catch(e:Exception){result="无法打开时间积木授权页面：${e.message}"}
            }){Text(if(apiGranted)"重新授权" else "授权时间积木读取")}
            Muted("同签名可直接读取；不同签名由时间积木授权。重启或撤销后可能需重新授权，后台不会弹窗。")
        } else {
            Muted("仅读取时间积木备份文件，不查询 API。已选文件夹、自动读取时间和历史核对记录保持不变。")
        }
        TextButton(enabled=!refreshing&&store.configured(ReviewTrack.PLAN),onClick={readNow(ReviewTrack.PLAN)}) {
            Text(if(refreshing)"正在读取…" else if(mode==ReviewSourceMode.API)"读取时间积木日程" else "读取时间积木备份")
        }
        Text("最近读取：${store.lastAttempt(ReviewTrack.PLAN).ifEmpty{"尚无读取结果"}}",style=MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("爱时间：备份文件",style=MaterialTheme.typography.bodyLarge)
        Muted("爱时间暂时只支持备份读取。")
    }

    SoftCard(a) {
        Text("备份文件夹",style=MaterialTheme.typography.titleLarge)
        listOf(ReviewTrack.PLAN,ReviewTrack.ACTUAL).forEach{track->
            val label=if(track==ReviewTrack.PLAN && mode==ReviewSourceMode.API)"时间积木备用备份" else if(track==ReviewTrack.PLAN)"时间积木备份" else "爱时间备份"
            val folder=store.read(track.storageKey)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label,style=MaterialTheme.typography.bodyLarge)
                    Muted(if(folder.isEmpty())"未授权" else "已选择：${Uri.parse(folder).lastPathSegment.orEmpty().substringAfterLast(':')}")
                }
                TextButton(onClick={if(track==ReviewTrack.PLAN)planPicker.launch(null) else actualPicker.launch(null)}){Text("选择文件夹")}
            }
        }
        Muted(if(mode==ReviewSourceMode.API)"时间积木文件夹仅用于 API 失败后的回退；爱时间始终使用备份。" else "两款应用均按所选备份文件夹读取。")
    }
    SoftCard(a) {
        Text("自动读取",style=MaterialTheme.typography.titleLarge)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            listOf(0,5,15).forEach{m->
                TextButton(onClick={setInterval(m)},modifier=Modifier.weight(1f),
                    colors=ButtonDefaults.textButtonColors(containerColor=if(interval==m)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {
                    Text(if(m==0)"手动" else "${m}分钟")
                }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            listOf(30,60,-1).forEach{m->
                TextButton(onClick={setInterval(m)},modifier=Modifier.weight(1f),
                    colors=ButtonDefaults.textButtonColors(containerColor=if(interval==m)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)) {Text(if(m==-1)"每天一次" else "${m}分钟")}
            }
        }
        if(interval==-1) {
            var editing by rememberSaveable { mutableStateOf(false) }
            var draftMinute by rememberSaveable { mutableIntStateOf(dailyMinute) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("每日读取时间", modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    if (!editing) draftMinute = dailyMinute
                    editing = !editing
                }) { Text(clockLabel(if (editing) draftMinute else dailyMinute)) }
            }
            if (editing) {
                TimeWheels(draftMinute) { draftMinute = it }
                PactDialogActions {
                    TextButton(onClick = { editing = false }) { Text("取消") }
                    TextButton(onClick = {
                        store.setDailyMinute(draftMinute)
                        ReviewDailyScheduler.schedule(context)
                        revision++
                        editing = false
                    }) { Text("保存") }
                }
            }
        }
        Muted(if(interval==-1)"每日定时尝试后台读取；受手机省电策略影响，可能延迟执行。" else "打开核对页和返回前台时读取一次；分钟间隔只在核对页前台生效。")
    }
    SoftCard(a) {
        Text("手动读取",style=MaterialTheme.typography.titleLarge)
        TextButton(enabled=!refreshing&&ReviewTrack.entries.any{store.configured(it)},onClick={
            readNow()
        }){Text(if(refreshing)"正在读取…" else "立即读取（今日）")}
        ReviewTrack.entries.forEach{track->
            val source=store.sourceStatus(track,today)
            val time=store.sourceReadTime(track,today)
            Text("${if(track==ReviewTrack.PLAN)"时间积木" else "爱时间"} · 当前配置：${if(track==ReviewTrack.PLAN)mode.label else "备份文件"}",style=MaterialTheme.typography.bodySmall)
            Text("今日快照实际来源：${source.ifEmpty{"尚无成功记录"}}",style=MaterialTheme.typography.bodySmall)
            val attemptTime=store.lastAttemptTime(track)
            Text("最近一次结果：${store.lastAttempt(track).ifEmpty{"尚无读取结果"}}",style=MaterialTheme.typography.bodySmall)
            if(attemptTime>0)Muted("尝试时间：${DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(attemptTime))}")
            if(store.sourceFailure(track,today).isNotEmpty()) Muted(store.sourceFailure(track,today))
            if(time>0) Muted("上次成功读取 ${DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(time))}")
        }
        if(store.read("last_daily_run").isNotEmpty())
            Muted("上次每日自动读取：${store.read("last_daily_run")} · ${store.read("last_daily_result")}")
        if(result.isNotEmpty())Text(result,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurface)
    }
}
