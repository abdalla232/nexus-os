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

// Render a bounded subset of Markdown without executing HTML or opening links.
private data class AnswerBlock(val kind:String,val text:String)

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
    source.lines().forEach{line->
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
    }
    flush()
    return blocks
}

@Composable
internal fun NexusAnswerText(source:String,compact:Boolean=false){
    val blocks=remember(source){answerBlocks(source)}
    val color=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(if(compact)6.dp else 12.dp)){
        blocks.forEach{block->
            when(block.kind){
                "code"->Surface(Modifier.fillMaxWidth(),shape=RoundedCornerShape(if(compact)8.dp else 12.dp),color=color.surfaceVariant){
                    Text(block.text,Modifier.horizontalScroll(rememberScrollState()).padding(if(compact)8.dp else 12.dp),style=MaterialTheme.typography.bodySmall.copy(fontFamily=FontFamily.Monospace,textDirection=TextDirection.Ltr),color=color.onSurface)
                }
                else->{
                    val text=block.text
                    val styled=buildAnnotatedString{
                        val pattern=Regex("\\*\\*([^*\\n]+)\\*\\*|\u0060([^\u0060\\n]+)\u0060")
                        var offset=0
                        pattern.findAll(text).forEach{match->
                            append(text.substring(offset,match.range.first))
                            val bold=match.groups[1]?.value
                            if(bold!=null)withStyle(SpanStyle(fontWeight=FontWeight.Bold)){append(bold)}
                            else withStyle(SpanStyle(fontFamily=FontFamily.Monospace,background=color.surfaceVariant)){append(match.groups[2]?.value.orEmpty())}
                            offset=match.range.last+1
                        }
                        append(text.substring(offset))
                    }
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
