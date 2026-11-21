package com.vera.selfpact

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private fun hsvColor(h:Float,s:Float,v:Float):Color =
    Color(AndroidColor.HSVToColor(floatArrayOf(h,s,v)))
private fun hsvHex(h:Float,s:Float,v:Float):String =
    "%06X".format(Locale.ROOT,AndroidColor.HSVToColor(floatArrayOf(h,s,v)) and 0xFFFFFF)

private val colorPresets=listOf(
    "#809B83","#858585","#424746","#527F80","#0B630C","#168B0C",
    "#6B4B0D","#51266C","#8E7EAA","#B29A76","#648DA4","#9E788F"
)

/** HSV square + hue bar, with both preset swatches and an editable HEX field. */
@Composable
internal fun AppearanceColorPicker(currentHex:String,onDismiss:()->Unit,onConfirm:(String)->Unit) {
    val initial=remember(currentHex) {
        FloatArray(3).also{
            AndroidColor.colorToHSV(runCatching{AndroidColor.parseColor(currentHex)}
                .getOrDefault(AndroidColor.rgb(82,127,147)),it)
        }
    }
    var hue by remember(currentHex){mutableFloatStateOf(initial[0])}
    var sat by remember(currentHex){mutableFloatStateOf(initial[1])}
    var value by remember(currentHex){mutableFloatStateOf(initial[2])}
    var hexInput by remember(currentHex){mutableStateOf(currentHex.removePrefix("#").uppercase(Locale.ROOT))}
    val isValid=Regex("[0-9a-fA-F]{6}").matches(hexInput)

    fun fromColor(hex:String) {
        val rgb=runCatching{AndroidColor.parseColor(hex)}.getOrNull() ?: return
        val hsv=FloatArray(3)
        AndroidColor.colorToHSV(rgb,hsv)
        hue=hsv[0];sat=hsv[1];value=hsv[2]
        hexInput="%06X".format(Locale.ROOT,rgb and 0xFFFFFF)
    }
    fun updateSquare(x:Float,y:Float,w:Int,h:Int) {
        if(w<=0||h<=0)return
        sat=(x/w).coerceIn(0f,1f)
        value=(1f-y/h).coerceIn(0f,1f)
        hexInput=hsvHex(hue,sat,value)
    }
    fun updateHue(x:Float,w:Int) {
        if(w<=0)return
        hue=(x/w).coerceIn(0f,1f)*359.99f
        hexInput=hsvHex(hue,sat,value)
    }
    val hueBrush=Brush.horizontalGradient(listOf(
        Color.Red,Color.Yellow,Color.Green,Color.Cyan,Color.Blue,Color.Magenta,Color.Red
    ))
    PactDialogFrame(onDismissRequest=onDismiss) {
        Text("选择颜色",style=MaterialTheme.typography.titleLarge)
        Box(Modifier.fillMaxWidth().aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
            .pointerInput(Unit){detectTapGestures{updateSquare(it.x,it.y,size.width,size.height)}}
            .pointerInput(Unit){detectDragGestures{change,_->
                updateSquare(change.position.x,change.position.y,size.width,size.height)
                change.consume()
            }}) {
            Canvas(Modifier.fillMaxSize()) {
                drawRect(brush=Brush.horizontalGradient(listOf(Color.White,hsvColor(hue,1f,1f))))
                drawRect(brush=Brush.verticalGradient(listOf(Color.Transparent,Color.Black)))
                val point=Offset(sat*size.width,(1f-value)*size.height)
                drawCircle(Color.Black,radius=10.dp.toPx(),center=point,style=Stroke(3.dp.toPx()))
                drawCircle(Color.White,radius=9.dp.toPx(),center=point,style=Stroke(2.dp.toPx()))
            }
        }
        Spacer(Modifier.height(3.dp))
        Canvas(Modifier.fillMaxWidth().height(20.dp).clip(RoundedCornerShape(10.dp))
            .pointerInput(Unit){detectTapGestures{updateHue(it.x,size.width)}}
            .pointerInput(Unit){detectDragGestures{change,_->
                updateHue(change.position.x,size.width)
                change.consume()
            }}) {
            drawRoundRect(brush=hueBrush,cornerRadius=androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()))
            val x=hue/359.99f*size.width
            drawLine(Color.White,Offset(x,0f),Offset(x,size.height),strokeWidth=3.dp.toPx())
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(37.dp).clip(RoundedCornerShape(7.dp))
                .background(hsvColor(hue,sat,value))
                .border(1.dp,MaterialTheme.colorScheme.outline,RoundedCornerShape(7.dp)))
            OutlinedTextField(value=hexInput,onValueChange={input->
                val normalized=input.trim().removePrefix("#").take(6).uppercase(Locale.ROOT)
                hexInput=normalized
                if(Regex("[0-9A-F]{6}").matches(normalized))fromColor("#$normalized")
            },modifier=Modifier.weight(1f),singleLine=true,label={Text("HEX")},
                keyboardOptions=KeyboardOptions(capitalization=KeyboardCapitalization.Characters))
        }
        colorPresets.chunked(6).forEach{row->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                row.forEach{hex->
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(8.dp))
                        .background(Color(AndroidColor.parseColor(hex)))
                        .border(if(hexInput.equals(hex.removePrefix("#"),true))2.dp else 0.dp,
                            MaterialTheme.colorScheme.onSurface,RoundedCornerShape(8.dp))
                        .clickable{fromColor(hex)})
                }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
            TextButton(onClick=onDismiss){Text("取消")}
            TextButton(enabled=isValid,onClick={onConfirm("#"+hexInput.uppercase(Locale.ROOT))}){Text("确定")}
        }
    }
}
