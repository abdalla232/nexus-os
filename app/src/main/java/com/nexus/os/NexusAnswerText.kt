package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.ContentCopy
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener

// Render a bounded subset of Markdown without executing HTML or opening links.
private data class AnswerBlock(val kind:String,val text:String)
private val inlineAnswerPattern=Regex("\\*\\*([^*\\n]+)\\*\\*|\u0060([^\u0060\\n]+)\u0060")

// Only fold a complete, standalone JSON value. Unfinished streaming data and
// ordinary prose remain visible, and the original answer is never mutated.
private fun jsonBlock(raw:String): String? = runCatching {
    val trimmed = raw.trim()
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return@runCatching null
    val input = JSONTokener(trimmed)
    val value = input.nextValue()
    if (input.nextClean() != '\u0000') return@runCatching null
    // Keep exact source characters, including price precision and key order.
    when(value) {
        is JSONObject, is JSONArray -> raw
        else -> null
    }
}.getOrNull()

private fun answerBlocks(source:String):List<AnswerBlock>{
    val blocks=mutableListOf<AnswerBlock>()
    val paragraph=mutableListOf<String>()
    var code=false
    fun flush(){
        if(paragraph.isNotEmpty()){
            blocks.add(AnswerBlock(if(code)"code"else "body",paragraph.joinToString("\n")))
            paragraph.clear()
        }
    }
    val lines=source.lines()
    var index=0
    while(index<lines.size){
        val line=lines[index]
        if(!code && (line.trimStart().startsWith("{") || line.trimStart().startsWith("["))){
            val candidate=StringBuilder()
            var match:String?=null
            var last=index
            // Bounded search supports multiline JSON without swallowing prose.
            for(end in index until minOf(lines.size,index+80)){
                if(end>index)candidate.append('\n')
                candidate.append(lines[end])
                if(candidate.length>16000)break
                val tail=lines[end].trimEnd()
                if(tail.endsWith("}")||tail.endsWith("]")){
                    match=jsonBlock(candidate.toString())
                    if(match!=null){last=end;break}
                }
            }
            if(match!=null){
                flush()
                blocks.add(AnswerBlock("json",match))
                index=last+1
                continue
            }
        }
        when{
            line.trimStart().startsWith("\u0060\u0060\u0060")->{
                flush();code=!code
            }
            code->paragraph.add(line)
            line.isBlank()->flush()
            Regex("^#{1,6}\\s+.*").matches(line)->{
                flush();blocks.add(AnswerBlock("heading",line.replaceFirst(Regex("^#{1,6}\\s+"),"")))
            }
            else->paragraph.add(line)
        }
        index++
    }
    flush()
    return blocks
}

@Composable
internal fun NexusAnswerText(source:String,compact:Boolean=false,arabic:Boolean=false){
    val core=remember(source,arabic){CoreResultPresentation.parse(source,arabic)}
    if(core!=null){
        CoreResultCard(core,source,arabic,compact)
        return
    }
    val blocks=remember(source){answerBlocks(source)}
    val color=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(if(compact)6.dp else 12.dp)){
        blocks.forEach{block->
            when(block.kind){
                "json"->JsonAnswerCard(block.text,arabic)
                "code"->Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(if(compact)8.dp else 12.dp),color=color.surfaceVariant){
                    Text(block.text,Modifier.horizontalScroll(rememberScrollState()).padding(if(compact)8.dp else 12.dp),style=MaterialTheme.typography.bodySmall.copy(fontFamily=FontFamily.Monospace,textDirection=TextDirection.Ltr),color=color.onSurface)
                }
                else->{
                    val text=block.text
                    val styled=remember(text,color.surfaceVariant){buildAnnotatedString{
                        var offset=0
                        inlineAnswerPattern.findAll(text).forEach{match->
                            append(text.substring(offset,match.range.first))
                            val bold=match.groups[1]?.value
                            if(bold!=null)withStyle(SpanStyle(fontWeight=FontWeight.Bold)){append(bold)}
                            else withStyle(SpanStyle(fontFamily=FontFamily.Monospace,background=color.surfaceVariant)){append(match.groups[2]?.value.orEmpty())}
                            offset=match.range.last+1
                        }
                        append(text.substring(offset))
                    }}
                    val style=if(compact){
                        if(block.kind=="heading")MaterialTheme.typography.titleMedium.copy(fontSize=16.sp,lineHeight=22.sp,fontWeight=FontWeight.SemiBold)
                        else MaterialTheme.typography.bodyMedium.copy(fontSize=14.sp,lineHeight=21.sp)
                    }else if(block.kind=="heading")MaterialTheme.typography.titleLarge.copy(fontWeight=FontWeight.SemiBold)else MaterialTheme.typography.bodyLarge
                    Text(styled,Modifier.fillMaxWidth(),style=style.copy(textDirection=TextDirection.ContentOrLtr),color=color.onSurface)
                }
            }
        }
    }
}


@Composable
private fun CoreResultCard(view:CoreView,raw:String,arabic:Boolean,compact:Boolean){
    val c=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(view.title,style=MaterialTheme.typography.titleMedium.copy(fontWeight=FontWeight.SemiBold))
        for(section in view.sections){
            Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),color=c.surfaceVariant.copy(alpha=.45f)){
                Column(Modifier.padding(if(compact)10.dp else 14.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
                    Text(section.title,style=MaterialTheme.typography.titleSmall.copy(fontWeight=FontWeight.SemiBold),color=c.primary)
                    for(field in section.fields){
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(field.label,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
                            Text(field.value,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium.copy(textDirection=TextDirection.ContentOrLtr,fontWeight=FontWeight.Medium),color=c.onSurface)
                        }
                    }
                }
            }
        }
        Text(view.note,style=MaterialTheme.typography.bodySmall,color=c.onSurfaceVariant)
        JsonAnswerCard(raw,arabic,rawDetails=true)
    }
}

@Composable
private fun JsonAnswerCard(value:String,arabic:Boolean,rawDetails:Boolean=false){
    val c=MaterialTheme.colorScheme
    val clipboard=LocalClipboardManager.current
    var expanded by remember(value){mutableStateOf(false)}
    Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),color=c.surfaceVariant.copy(alpha=.65f)){
        Column(Modifier.padding(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick={expanded=!expanded},modifier=Modifier.weight(1f)){
                    Text(if(rawDetails){if(arabic)"عرض البيانات الخام · JSON" else "View raw data · JSON"}else{if(arabic)"بيانات منظمة · JSON" else "Structured data · JSON"},style=MaterialTheme.typography.labelLarge)
                    Icon(Icons.Outlined.KeyboardArrowDown,if(arabic)"عرض أو طي البيانات" else "Toggle data",modifier=Modifier.size(18.dp))
                }
                IconButton(onClick={clipboard.setText(AnnotatedString(value))}){
                    Icon(Icons.Outlined.ContentCopy,if(arabic)"نسخ البيانات" else "Copy data",modifier=Modifier.size(18.dp))
                }
            }
            if(expanded)Text(value,Modifier.horizontalScroll(rememberScrollState()).padding(8.dp),
                style=MaterialTheme.typography.bodySmall.copy(fontFamily=FontFamily.Monospace,textDirection=TextDirection.Ltr),color=c.onSurface)
        }
    }
}
