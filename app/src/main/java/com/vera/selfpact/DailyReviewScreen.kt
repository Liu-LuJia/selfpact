package com.vera.selfpact

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private fun reviewIcon(name:String, draw:androidx.compose.ui.graphics.vector.PathBuilder.()->Unit)=
    ImageVector.Builder(name,24.dp,24.dp,24f,24f).apply {
        path(fill=null,stroke=SolidColor(Color.Black),strokeLineWidth=1.8f,
            strokeLineCap=androidx.compose.ui.graphics.StrokeCap.Round,
            strokeLineJoin=androidx.compose.ui.graphics.StrokeJoin.Round,pathBuilder=draw)
    }.build()
@Composable
private fun ReviewTodayButton(enabled:Boolean,onClick:()->Unit) {
    val ink=MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=if(enabled)1f else .38f)
    IconButton(onClick=onClick,enabled=enabled,modifier=Modifier.semantics{contentDescription="回到今日"}) {
        Canvas(Modifier.size(24.dp)) {
            val u=size.width/24f
            val stroke=1.7f*u
            drawRoundRect(ink,Offset(3f*u,5f*u),Size(18f*u,16f*u),CornerRadius(2.5f*u),style=Stroke(stroke))
            drawLine(ink,Offset(3f*u,10f*u),Offset(21f*u,10f*u),stroke)
            drawLine(ink,Offset(8f*u,3f*u),Offset(8f*u,7f*u),stroke,androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(ink,Offset(16f*u,3f*u),Offset(16f*u,7f*u),stroke,androidx.compose.ui.graphics.StrokeCap.Round)
            drawRoundRect(ink,Offset(7f*u,13f*u),Size(4f*u,4f*u),CornerRadius(.7f*u))
        }
    }
}
private val RefreshGlyph=reviewIcon("Refresh"){moveTo(20f,4f);lineTo(20f,10f);lineTo(14f,10f);moveTo(20f,10f);curveTo(18f,3f,8f,2f,4f,9f);curveTo(0f,18f,13f,26f,20f,17f)}
private val LeftGlyph=reviewIcon("Left"){moveTo(14f,6f);lineTo(8f,12f);lineTo(14f,18f)}
private val RightGlyph=reviewIcon("Right"){moveTo(10f,6f);lineTo(16f,12f);lineTo(10f,18f)}

private data class ReviewPreview(val plans:List<ReviewEvent>,val actual:List<ReviewEvent>,
    val marks:Map<String,Int>,val settled:Boolean)

private data class ReviewFocus(val track:ReviewTrack,val key:String)

@Composable
private fun ReviewMarkButton(value:Int,enabled:Boolean,onClick:()->Unit,modifier:Modifier=Modifier) {
    IconButton(onClick=onClick,enabled=enabled,modifier=modifier.size(48.dp)) {
        when(value) {
            1 -> Icon(PactIcons.Check,"履约",tint=MaterialTheme.colorScheme.primary)
            2 -> Icon(PactIcons.Cancel,"未履约",tint=MaterialTheme.colorScheme.primary)
            else -> Box(Modifier.size(25.dp).border(1.5.dp,MaterialTheme.colorScheme.outline,CircleShape))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DailyReviewScreen(foreground:Boolean,balanced:Boolean=false) {
    val context=LocalContext.current.applicationContext
    val store=remember{ReviewStore(context)}
    val repo=remember{PactRepository.shared(context)}
    val sources=remember{ReviewSources(context,store)}
    val scope=rememberCoroutineScope()
    var day by remember{mutableStateOf(LocalDate.now())}
    var plans by remember{mutableStateOf(emptyList<ReviewEvent>())}
    var actual by remember{mutableStateOf(emptyList<ReviewEvent>())}
    var marks by remember{mutableStateOf<Map<String,Int>>(emptyMap())}
    var loading by remember{mutableStateOf(false)}
    var showLoading by remember{mutableStateOf(false)}
    var hasPreview by remember{mutableStateOf(false)}
    val previews=remember{linkedMapOf<LocalDate,ReviewPreview>()}
    var message by remember{mutableStateOf("")}
    var sourceError by remember{mutableStateOf("")}
    var calendar by remember{mutableStateOf(false)}
    var focus by remember{mutableStateOf<ReviewFocus?>(null)}
    var settle by remember{mutableStateOf(false)}
    var settled by remember{mutableStateOf(false)}
    var choices by remember{mutableStateOf(emptyList<Pact>())}
    var pactId by remember{mutableStateOf(store.read("pact"))}
    var reason by remember{mutableStateOf("")}
    var ready by remember{mutableStateOf(false)}

    val hasSources=ReviewTrack.entries.any{store.configured(it)}
    fun showPreview(value:ReviewPreview) {
        plans=value.plans;actual=value.actual;marks=value.marks;settled=value.settled;hasPreview=true
    }
    fun refresh() {
        if(loading)return
        loading=true;ready=false
        val date=day
        scope.launch {
            try {
                // Local preview first; external provider/ZIP reads never clear the visible day.
                val preview=withContext(Dispatchers.IO) {
                    synchronized(ReviewDataLock.lock) {
                        val p=runCatching{store.cached(ReviewTrack.PLAN,date)}
                        val a=runCatching{store.cached(ReviewTrack.ACTUAL,date)}
                        if(p.isFailure&&a.isFailure)null else ReviewPreview(p.getOrDefault(emptyList()),
                            a.getOrDefault(emptyList()),store.decisions(date),repo.reviewSettled(date.toString()))
                    }
                }
                if(day==date&&preview!=null)showPreview(preview)
                if(!hasSources) {
                    sourceError="请先到 设置 → 核对来源 设置时间积木来源和爱时间备份文件夹"
                    return@launch
                }
                val result=withContext(Dispatchers.IO) {
                    val locked=repo.reviewSettled(date.toString())
                    val p=runCatching{if(locked)store.cached(ReviewTrack.PLAN,date) else store.importDay(sources.forTrack(ReviewTrack.PLAN),date)}
                    val a=runCatching{if(locked)store.cached(ReviewTrack.ACTUAL,date) else store.importDay(sources.forTrack(ReviewTrack.ACTUAL),date)}
                    val current=synchronized(ReviewDataLock.lock) {
                        ReviewPreview(runCatching{store.cached(ReviewTrack.PLAN,date)}.getOrDefault(emptyList()),
                            runCatching{store.cached(ReviewTrack.ACTUAL,date)}.getOrDefault(emptyList()),
                            store.decisions(date),repo.reviewSettled(date.toString()))
                    }
                    Triple(p,a,current)
                }
                if(day==date) {
                    showPreview(result.third)
                    ready=result.first.isSuccess&&result.second.isSuccess
                    sourceError=if(ready)"" else listOfNotNull(
                        result.first.exceptionOrNull()?.message?.let{"时间积木：$it"},
                        result.second.exceptionOrNull()?.message?.let{"爱时间：$it"}
                    ).joinToString("；")+"。已保留上次快照，当前不能结算。"
                    val selected=focus
                    if(selected!=null&&(if(selected.track==ReviewTrack.PLAN)plans else actual).none{it.key==selected.key})focus=null
                }
            } catch(e:kotlinx.coroutines.CancellationException) {throw e}
            catch(e:Exception) {sourceError=e.message ?: "备份读取失败"}
            finally{loading=false}
        }
    }
    fun selectDate(d:LocalDate) {
        if(loading||d==day)return
        if(hasPreview) {
            previews[day]=ReviewPreview(plans,actual,marks,settled)
            if(previews.size>32)previews.remove(previews.keys.first())
        }
        day=d
        val preview=previews[d]
        if(preview!=null)showPreview(preview) else {
            plans=emptyList();actual=emptyList();marks=emptyMap();settled=false;hasPreview=false
        }
        focus=null;ready=false;sourceError=""
    }
    fun mark(e:ReviewEvent) {
        if(settled||loading)return
        try{synchronized(ReviewDataLock.lock) {
            check(store.cached(ReviewTrack.PLAN,day).any{it.key==e.key}) {"日程已更新，请刷新后重新确认"}
            val current=store.decisions(day)
            val updated=current+(e.key to (((current[e.key]?:0)+1)%3))
            store.saveDecisions(day,updated);marks=updated
        }}
        catch(ex:Exception){message=ex.message ?: "保存失败"}
    }
    fun commitReview(selectedPactId:String,breachReason:String) {
        if(loading||settled||!ready)return
        val date=day
        val expectedPlans=plans
        val expectedActual=actual
        val expectedMarks=marks
        val groups=reviewPeriods(expectedPlans,expectedMarks)
        val hasBreach=groups.any{it.isNotEmpty()}
        loading=true
        scope.launch {
            try {
                withContext(Dispatchers.IO){synchronized(ReviewDataLock.lock) {
                    check(expectedPlans.isNotEmpty()&&expectedPlans.all{expectedMarks[it.key] in 1..2}) {"还有未核对的项目"}
                    check(store.cached(ReviewTrack.PLAN,date).map{it.key}==expectedPlans.map{it.key} &&
                        store.cached(ReviewTrack.ACTUAL,date).map{it.key}==expectedActual.map{it.key} &&
                        store.decisions(date)==expectedMarks) {"日程或勾叉已更新，请刷新后重新确认"}
                    repo.settleReview(date.toString(),if(hasBreach)selectedPactId else "",groups,if(hasBreach)breachReason else "")
                    if(hasBreach)store.save("pact",selectedPactId)
                }}
                if(day==date){settled=true;settle=false}
            } catch(e:kotlinx.coroutines.CancellationException){throw e}
            catch(e:Exception){message=e.message ?: "结算失败"}
            finally{loading=false}
        }
    }
    LaunchedEffect(loading) {
        showLoading=false
        if(loading) {delay(300);showLoading=true}
    }
    LaunchedEffect(day,foreground) {
        if(!foreground)return@LaunchedEffect
        // Always reread on entry/resume, then poll only while this page is visible.
        val interval=store.refreshMinutes()
        while(true) {
            refresh()
            if(interval<=0)break
            delay(interval*60_000L)
        }
    }
    val density=LocalDensity.current
    val textMeasurer=rememberTextMeasurer()
    val titleStyle=LocalTextStyle.current.copy(fontSize=11.sp)
    val timeStyle=LocalTextStyle.current.copy(fontSize=8.sp)
    val titleHeight=with(density){textMeasurer.measure("国Ag",titleStyle,maxLines=1).size.height.toDp().value}
    val timeHeight=with(density){textMeasurer.measure("00:00–00:00",timeStyle,maxLines=1).size.height.toDp().value}
    // 4dp between event boundaries and card + 4dp card padding + rounding headroom.
    val minimumActualHeight=if(balanced)titleHeight+9f else 0f
    val scale=remember(plans,actual,minimumActualHeight){ReviewScale(plans,actual,minimumActualHeight)}
    val checks=remember(scale){scale.checkPositions()}
    val planOverlaps=remember(plans){reviewOverlaps(plans)}
    val actualOverlaps=remember(actual){reviewOverlaps(actual)}
    val layers=remember(plans,actual) {
        listOf(actual,plans).map{events->events.sortedWith(compareByDescending<ReviewEvent>{it.duration}.thenBy{it.start})}
    }
    val selected=focus?.let{f->(if(f.track==ReviewTrack.PLAN)plans else actual).firstOrNull{it.key==f.key}}
    val dark=MaterialTheme.colorScheme.background.luminance()<0.3f
    val divider=MaterialTheme.colorScheme.outline.copy(alpha=.22f)

    Column(Modifier.fillMaxSize().padding(horizontal=10.dp).padding(bottom=5.dp),
        verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth().height(42.dp),verticalAlignment=Alignment.CenterVertically) {
            ReviewTodayButton(enabled=!loading){selectDate(LocalDate.now())}
            IconButton(onClick={selectDate(day.minusWeeks(1))},enabled=!loading){Icon(LeftGlyph,"上一周",Modifier.size(20.dp))}
            TextButton(onClick={calendar=true},modifier=Modifier.weight(1f),enabled=!loading) {
                Text("${day.year}年 ${day.monthValue}月",fontSize=14.sp,maxLines=1)
            }
            IconButton(onClick={selectDate(day.plusWeeks(1))},enabled=!loading){Icon(RightGlyph,"下一周",Modifier.size(20.dp))}
            IconButton(onClick={refresh()},enabled=!loading){Icon(RefreshGlyph,"重新读取计划与实际记录",Modifier.size(22.dp))}
        }
        Row(Modifier.fillMaxWidth().height(48.dp)) {
            val monday=day.minusDays((day.dayOfWeek.value-1).toLong())
            repeat(7){i->
                val d=monday.plusDays(i.toLong())
                Column(Modifier.weight(1f).fillMaxHeight().clip(MaterialTheme.shapes.small)
                    .background(if(d==day)MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable(enabled=!loading){selectDate(d)},
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    Text(listOf("一","二","三","四","五","六","日")[i],fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${d.dayOfMonth}",fontSize=16.sp)
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if(loading&&showLoading)LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if(sourceError.isNotEmpty())Text(sourceError,color=MaterialTheme.colorScheme.error,fontSize=10.sp,maxLines=2)

        Column(Modifier.weight(1f).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().height(29.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("时间",Modifier.width(40.dp),fontSize=10.sp)
                Text("实际记录",Modifier.weight(1f),fontSize=11.sp)
                Text("计划日程",Modifier.weight(1f),fontSize=11.sp)
                Text("履约",Modifier.width(48.dp),fontSize=10.sp)
            }
            HorizontalDivider(color=divider,thickness=.7.dp)
            if(plans.isEmpty()&&actual.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center) {
                    val emptyMessage=when {
                        loading -> if(showLoading&&!hasPreview)"正在读取…" else ""
                        !hasSources -> "请在设置中配置核对来源"
                        sourceError.isNotEmpty() -> "读取未成功，暂无可显示快照"
                        !hasPreview -> ""
                        else -> "这一天暂无日程"
                    }
                    if(emptyMessage.isNotEmpty())Text(emptyMessage,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val totalWidth=maxWidth
                val viewportHeight=maxHeight.value
                val col=(totalWidth-88.dp)/2
                var scrollPx by remember(day){mutableFloatStateOf(0f)}
                val maxScroll=with(density){(scale.height-viewportHeight).coerceAtLeast(0f).dp.toPx()}
                LaunchedEffect(maxScroll){scrollPx=scrollPx.coerceIn(0f,maxScroll)}
                val scrollTop=with(density){scrollPx.coerceIn(0f,maxScroll).toDp().value}
                val scrolling=rememberScrollableState { delta ->
                    val previous=scrollPx
                    scrollPx=(scrollPx-delta).coerceIn(0f,maxScroll)
                    previous-scrollPx
                }
                // Measure only the viewport. A one-minute record can make a balanced
                // day taller than Android's packed layout constraints permit.
                Box(Modifier.fillMaxSize().clipToBounds()
                    .scrollable(scrolling,Orientation.Vertical)
                    .semantics {
                        verticalScrollAxisRange=ScrollAxisRange({scrollPx},{maxScroll})
                        scrollBy { _, y ->
                            val previous=scrollPx
                            scrollPx=(scrollPx+y).coerceIn(0f,maxScroll)
                            previous!=scrollPx
                        }
                    }
                    .clickable(interactionSource=remember{MutableInteractionSource()},indication=null){focus=null}) {
                    var previousLabel=-40f
                    scale.points.forEach{time->
                        val top=scale.y(time)-scrollTop
                        if(top<0f||top>viewportHeight)return@forEach
                        HorizontalDivider(Modifier.offset(y=top.dp),thickness=.5.dp,color=divider)
                        if(top-previousLabel>=28f) {
                            previousLabel=top
                            Text(reviewTime(time),Modifier.offset(y=top.dp).width(40.dp),
                                fontSize=9.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    listOf(actual,plans).forEachIndexed{index,events->
                        val track=if(index==1)ReviewTrack.PLAN else ReviewTrack.ACTUAL
                        val x=40.dp+col*index
                        val width=col-6.dp
                        val base=if(index==1)MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh

                        // Long events are underneath short events. All have the same width.
                        layers[index].forEach{e->
                            val top=scale.y(e.start)+2f-scrollTop
                            val height=(scale.y(e.end)-scale.y(e.start)-4f).coerceAtLeast(8f)
                            val slice=reviewViewportSlice(top,height,viewportHeight) ?: return@forEach
                            val shape=MaterialTheme.shapes.small
                            val showTime=height>=maxOf(37f,titleHeight+timeHeight+4f)
                            val textHeight=titleHeight+if(showTime)timeHeight else 0f
                            val textTop=top+(height-textHeight)/2f-slice.top
                            Box(Modifier.offset(x=x,y=slice.top.dp).width(width).height(slice.height.dp)
                                .clipToBounds()
                                .drawBehind {
                                    translate(top=(top-slice.top).dp.toPx()) {
                                        drawOutline(shape.createOutline(Size(size.width,height.dp.toPx()),layoutDirection,this),base)
                                    }
                                }.clickable{focus=ReviewFocus(track,e.key)}) {
                                if(textTop+textHeight>0f&&textTop<slice.height) {
                                    Column(Modifier.offset(y=textTop.dp).fillMaxWidth().height(textHeight.dp)
                                        .padding(horizontal=6.dp),verticalArrangement=Arrangement.Center) {
                                        Text(e.title,style=titleStyle,maxLines=1,overflow=TextOverflow.Ellipsis)
                                        if(showTime)Text("${reviewTime(e.start)}–${reviewTime(e.end)}",
                                            style=timeStyle,maxLines=1,overflow=TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        // Stripe only the shared intervals; tapping the stripes rotates selection.
                        (if(index==1)planOverlaps else actualOverlaps).forEach{overlap->
                            val top=scale.y(overlap.start)-scrollTop
                            val height=(scale.y(overlap.end)-scale.y(overlap.start)).coerceAtLeast(1f)
                            val slice=reviewViewportSlice(top,height,viewportHeight) ?: return@forEach
                            val stripe=MaterialTheme.colorScheme.primary.copy(alpha=.5f)
                            Canvas(Modifier.offset(x=x,y=slice.top.dp).width(width).height(slice.height.dp).clipToBounds()
                                .clickable{
                                    val current=if(focus?.track==track)focus?.key else null
                                    focus=ReviewFocus(track,cycleReviewEvent(overlap.events,current).key)
                                }) {
                                val spacing=14.dp.toPx()
                                val stroke=5.dp.toPx()
                                var endX=-((slice.top-top).dp.toPx()%spacing)
                                while(endX<size.width+size.height) {
                                    drawLine(stripe,Offset(endX-size.height,size.height),Offset(endX,0f),strokeWidth=stroke)
                                    endX+=spacing
                                }
                            }
                        }
                        // Draw the selected outline above stripes, without stealing touch events.
                        val selectedEvent=events.firstOrNull{focus?.track==track&&focus?.key==it.key}
                        if(selectedEvent!=null) {
                            val top=scale.y(selectedEvent.start)+1f-scrollTop
                            val height=(scale.y(selectedEvent.end)-scale.y(selectedEvent.start)-2f).coerceAtLeast(10f)
                            val shape=MaterialTheme.shapes.small
                            val ink=MaterialTheme.colorScheme.primary
                            val slice=reviewViewportSlice(top,height,viewportHeight)
                            if(slice!=null)Canvas(Modifier.offset(x=x,y=slice.top.dp).width(width).height(slice.height.dp)) {
                                translate(top=(top-slice.top).dp.toPx()) {
                                    drawOutline(shape.createOutline(Size(size.width,height.dp.toPx()),layoutDirection,this),ink,style=Stroke(2.dp.toPx()))
                                }
                            }
                        }
                    }
                    plans.forEach{e->
                        val checkTop=(checks[e.key]?:scale.y(e.start))-24f-scrollTop
                        if(reviewViewportSlice(checkTop,48f,viewportHeight)==null)return@forEach
                        ReviewMarkButton(marks[e.key]?:0,!settled&&!loading,{mark(e)},
                            Modifier.offset(x=totalWidth-48.dp,y=checkTop.dp)
                                .semantics{contentDescription="${e.title}，${reviewTime(e.start)}至${reviewTime(e.end)}，履约状态"})
                    }
                }
            }
        }

        // No raised card: a fixed, translucent strip immediately above navigation.
        HorizontalDivider(Modifier.fillMaxWidth(),thickness=1.dp,color=divider)
        Row(Modifier.fillMaxWidth().background(Color.Black.copy(alpha=if(dark).32f else .045f))
            .heightIn(min=65.dp).padding(horizontal=10.dp,vertical=5.dp),
            verticalAlignment=Alignment.CenterVertically) {
            if(selected!=null&&focus!=null) {
                val siblings=(if(focus?.track==ReviewTrack.PLAN)plans else actual)
                    .filter{it.start<selected.end&&it.end>selected.start}
                    .sortedWith(compareBy<ReviewEvent>({it.duration},{it.start},{it.key}))
                Column(Modifier.weight(1f)) {
                    Text(selected.title,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text("${reviewTime(selected.start)}–${reviewTime(selected.end)} · ${selected.duration}分"+
                        if(siblings.size>1)" · ${siblings.indexOfFirst{it.key==selected.key}+1}/${siblings.size} 重叠" else "",
                        fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(selected.note.isNotBlank())Text(selected.note,fontSize=10.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
                if(focus?.track==ReviewTrack.PLAN)
                    ReviewMarkButton(marks[selected.key]?:0,!settled&&!loading,{mark(selected)})
            } else {
                Column(Modifier.weight(1f)) {
                    Text("${plans.count{(marks[it.key]?:0)>0}} / ${plans.size} 已核对",fontSize=14.sp)
                    Text("履约 ${plans.count{marks[it.key]==1}} 项 · 未履约 ${plans.count{marks[it.key]==2}} 项",
                        fontSize=10.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(enabled=ready&&!loading&&!settled&&plans.isNotEmpty(),onClick={
                    if(plans.any{(marks[it.key]?:0)==0})message="还有未核对的项目，空白不会算作违约。"
                    else if(reviewPeriods(plans,marks).all{it.isEmpty()})commitReview("","")
                    else {
                        loading=true
                        scope.launch {
                            try {
                                choices=withContext(Dispatchers.IO){repo.snapshot().pacts.filter{it.recurring&&it.status=="open"}}
                                settle=true
                            } catch(e:kotlinx.coroutines.CancellationException){throw e}
                            catch(e:Exception){message=e.message ?: "读取承诺失败"}
                            finally{loading=false}
                        }
                    }
                }){Text(if(settled)"已结算" else "结算")}
            }
        }
    }
    if(calendar) {
        val state=rememberDatePickerState(initialSelectedDateMillis=day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(shape=MaterialTheme.shapes.large,
            colors=DatePickerDefaults.colors(containerColor=MaterialTheme.colorScheme.surface),
            onDismissRequest={calendar=false},
            confirmButton={TextButton(onClick={
                state.selectedDateMillis?.let{selectDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())}
                calendar=false
            }){Text("确定")}},
            dismissButton={TextButton(onClick={calendar=false}){Text("取消")}}) {
            DatePicker(state,showModeToggle=false,
                colors=DatePickerDefaults.colors(containerColor=MaterialTheme.colorScheme.surface))
        }
    }
    if(message.isNotEmpty())PactAlertDialog(onDismissRequest={message=""},title={Text("提示")},text={Text(message)},
        confirmButton={TextButton(onClick={message=""}){Text("知道了")}})
    if(settle) {
        val groups=reviewPeriods(plans,marks)
        PactAlertDialog(onDismissRequest={if(!loading)settle=false},title={Text("结算 $day")},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(groups.mapIndexed{i,g->"${listOf("上午","下午","晚上")[i]}：${if(g.isEmpty())"无违约" else "违约 1 次"}"}.joinToString("\n"))
                Text("跨时段未履约按覆盖时段计入。",style=MaterialTheme.typography.bodyMedium)
                if(groups.any{it.isNotEmpty()}) {
                    Text("登记到长期合约",style=MaterialTheme.typography.bodyMedium)
                    Column {
                        choices.forEach{p->
                            Row(Modifier.fillMaxWidth().clickable{pactId=p.id},verticalAlignment=Alignment.CenterVertically) {
                                RadioButton(selected=p.id==pactId,onClick={pactId=p.id});Text(p.title)
                            }
                        }
                    }
                    if(choices.isEmpty())Text("请先在合约页新建长期承诺和处罚。")
                    OutlinedTextField(value=reason,onValueChange={reason=it.take(3000)},label={Text("违约原因")},modifier=Modifier.fillMaxWidth())
                }
            }},
            confirmButton={TextButton(enabled=ready&&!loading&&(groups.all{it.isEmpty()}||
                (choices.any{it.id==pactId}&&reason.isNotBlank())),onClick={commitReview(pactId,reason)}){Text("确认结算")}},
            dismissButton={TextButton(onClick={settle=false},enabled=!loading){Text("返回")}})
    }
}
