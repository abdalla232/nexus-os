package com.nexus.os

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun ForgeReviewDialog(title:String,close:()->Unit,footer:@Composable ()->Unit={},content:@Composable ColumnScope.()->Unit){
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=true)){
        Surface(Modifier.fillMaxWidth(.96f).fillMaxHeight(.88f),shape=MaterialTheme.shapes.extraLarge){
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    IconButton(onClick=close,modifier=Modifier.size(48.dp)){Icon(Icons.Outlined.Close,"Close / إغلاق")}
                }
                HorizontalDivider()
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
                HorizontalDivider()
                Box(Modifier.fillMaxWidth().padding(bottom=8.dp)){footer()}
            }
        }
    }
}

// Presentation only: render simple bold and inline code, not links or executable markup.
@Composable
internal fun ForgeMarkdown(value:String){
    val tokens=remember{Regex("""\*\*([^*\n]+)\*\*|`([^`\n]+)`""")}
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        value.lineSequence().forEach{raw->
            val line=raw.trim()
            if(line.isNotEmpty()){
                val heading=line.startsWith("#")
                val text=if(heading)line.trimStart('#').trim() else if(line.startsWith("- "))"• "+line.drop(2) else line
                val formatted=buildAnnotatedString{
                    var pos=0
                    tokens.findAll(text).forEach{m->
                        append(text.substring(pos,m.range.first))
                        val bold=m.groups[1]?.value
                        if(bold!=null)withStyle(SpanStyle(fontWeight=FontWeight.Bold)){append(bold)}
                        else withStyle(SpanStyle(fontFamily=FontFamily.Monospace)){append("\u2066");append(m.groups[2]?.value.orEmpty());append("\u2069")}
                        pos=m.range.last+1
                    }
                    append(text.substring(pos))
                }
                Text(formatted,modifier=Modifier.fillMaxWidth(),style=(if(heading)MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium).copy(textDirection=TextDirection.ContentOrLtr,textAlign=TextAlign.Start))
            }
        }
    }
}
@Composable
internal fun ForgeDiff(diff:String){
    val green=if(MaterialTheme.colorScheme.background.red<0.5f)Color(0xff8fe0aa) else Color(0xff176638)
    val red=MaterialTheme.colorScheme.error
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr){
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant,MaterialTheme.shapes.medium).padding(8.dp).horizontalScroll(rememberScrollState())){
        diff.lineSequence().forEach{line->
            val color=when{line.startsWith("+++")||line.startsWith("---")->MaterialTheme.colorScheme.primary
                line.startsWith("+")->green
                line.startsWith("-")->red
                else->MaterialTheme.colorScheme.onSurface}
            Text(line,color=color,softWrap=false,style=MaterialTheme.typography.bodySmall.copy(fontFamily=FontFamily.Monospace,textDirection=TextDirection.Ltr,textAlign=TextAlign.Left))
        }
    }
}
}
