package com.nexus.os

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun nexusColors(dark:Boolean,accent:Int):ColorScheme{
    val p=Color(if(dark)ExperienceDarkAccents[accent] else ExperienceAccents[accent])
    val bg=if(dark)Color(0xff101c1b) else Color(0xffdce9e7)
    val fg=if(dark)Color(0xffe6f3ef) else Color(0xff142b29)
    val surface=if(dark)Color(0xff1d302d) else Color(0xfff0f7f6)
    val variant=lerp(surface,p,if(dark).12f else .09f)
    val container=lerp(surface,p,if(dark).23f else .18f)
    return if(dark)darkColorScheme(primary=p,onPrimary=Color(0xff151520),primaryContainer=container,onPrimaryContainer=fg,
        secondary=p,secondaryContainer=variant,onSecondaryContainer=fg,tertiary=Color(0xff99d4c3),onTertiary=Color(0xff102b24),
        background=bg,onBackground=fg,surface=surface,onSurface=fg,surfaceVariant=variant,onSurfaceVariant=Color(0xffbfc0d0),
        surfaceContainer=surface,surfaceContainerLow=lerp(surface,bg,.5f),surfaceContainerHigh=variant,
        outline=Color(0xff737586),outlineVariant=Color(0xff3d4050))
    else lightColorScheme(primary=p,onPrimary=Color.White,primaryContainer=container,onPrimaryContainer=fg,
        secondary=p,secondaryContainer=variant,onSecondaryContainer=fg,tertiary=Color(0xff286e5c),onTertiary=Color.White,
        background=bg,onBackground=fg,surface=surface,onSurface=fg,surfaceVariant=variant,onSurfaceVariant=Color(0xff575a6a),
        surfaceContainer=surface,surfaceContainerLow=lerp(surface,bg,.5f),surfaceContainerHigh=variant,
        outline=Color(0xff6d8b84),outlineVariant=Color(0xffd1e4df))
}
internal val NexusShapes=Shapes(extraSmall=RoundedCornerShape(8.dp),small=RoundedCornerShape(12.dp),
    medium=RoundedCornerShape(18.dp),large=RoundedCornerShape(24.dp),extraLarge=RoundedCornerShape(28.dp))
internal val NexusTypography=Typography().let{base->base.copy(
    headlineLarge=base.headlineLarge.copy(fontWeight=FontWeight.Bold),
    headlineMedium=base.headlineMedium.copy(fontWeight=FontWeight.SemiBold),
    headlineSmall=base.headlineSmall.copy(fontWeight=FontWeight.SemiBold),
    titleLarge=base.titleLarge.copy(fontWeight=FontWeight.SemiBold),
    titleMedium=base.titleMedium.copy(fontWeight=FontWeight.SemiBold),
    bodyMedium=base.bodyMedium.copy(lineHeight=21.sp),
    bodySmall=base.bodySmall.copy(lineHeight=18.sp),
    labelMedium=base.labelMedium.copy(fontWeight=FontWeight.Medium))}
internal fun moduleTint(id:String):Color=when(id){
    "ai"->Color(0xff7863bf);"terminal","tools"->Color(0xff4c667d);"files","library"->Color(0xff99652e)
    "gmgn","trading","paper","auto"->Color(0xff287c68);"forge","scripts","skills"->Color(0xff526fb3)
    "guardian","recovery"->Color(0xff8065a1);"tasks","activity","jobs"->Color(0xffa65e79)
    else->Color(0xff667488)
}
@Composable internal fun ModuleIcon(id:String,icon:ImageVector,modifier:Modifier=Modifier){
    val tint=moduleTint(id)
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(tint,lerp(tint,Color.Black,.16f)))),contentAlignment=Alignment.Center){
        Icon(icon,null,tint=Color.White,modifier=Modifier.size(24.dp))
    }
}
@Composable internal fun NexusSection(title:String,subtitle:String?=null){
    Row(Modifier.fillMaxWidth().padding(top=10.dp,bottom=3.dp),verticalAlignment=Alignment.CenterVertically){
        Text(title,style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
        if(subtitle!=null)Text(subtitle,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.widthIn(max=140.dp))
    }
}
@Composable internal fun ModuleHeading(id:String,title:String,subtitle:String,icon:ImageVector){
    Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        ModuleIcon(id,icon,Modifier.size(48.dp))
        Column(Modifier.weight(1f)){Text(title,style=MaterialTheme.typography.titleLarge);Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
}
@Composable internal fun ModuleRow(id:String,title:String,subtitle:String,icon:ImageVector,onOpen:()->Unit){
    Surface(onClick=onOpen,modifier=Modifier.fillMaxWidth().heightIn(min=70.dp),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surface,
        border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            ModuleIcon(id,icon,Modifier.size(44.dp))
            Column(Modifier.weight(1f)){
                Text(title,style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}
@Composable internal fun NexusDock(screen:String,arabic:Boolean,open:(String)->Unit){
    fun tr(a:String,e:String)=if(arabic)a else e
    val entries=listOf(Triple("home",tr("الرئيسية","Home"),Icons.Outlined.Home),Triple("apps",tr("التطبيقات","Apps"),Icons.Outlined.Apps),
        Triple("ai","Codex",Icons.Outlined.SmartToy),Triple("gmgn",tr("السوق","Market"),Icons.Outlined.ShowChart),Triple("activity",tr("النشاط","Activity"),Icons.Outlined.Notifications))
    Surface(Modifier.fillMaxWidth().padding(top=6.dp,bottom=5.dp),shape=RoundedCornerShape(28.dp),color=MaterialTheme.colorScheme.surface.copy(alpha=.94f),
        border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),shadowElevation=3.dp,tonalElevation=1.dp){
        Row(Modifier.fillMaxWidth().padding(4.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)){
            entries.forEach{(id,title,icon)->
                val active=screen==id||(id=="gmgn"&&screen in listOf("trading","paper","auto"))
                Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable{open(id)}.heightIn(min=58.dp).padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Box(Modifier.width(42.dp).height(28.dp).clip(RoundedCornerShape(14.dp)).background(if(active)MaterialTheme.colorScheme.primaryContainer else Color.Transparent),contentAlignment=Alignment.Center){
                        Icon(icon,title,Modifier.size(22.dp),tint=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(title,style=MaterialTheme.typography.labelSmall,maxLines=1,color=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable internal fun NexusGlassCard(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){
    Card(modifier,shape=MaterialTheme.shapes.large,
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface.copy(alpha=.94f)),
        border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),
        elevation=CardDefaults.cardElevation(defaultElevation=2.dp),content=content)
}
@Composable internal fun NexusAction(label:String,icon:ImageVector,onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,primary:Boolean=true){
    if(primary){
        Button(onClick=onClick,enabled=enabled,modifier=modifier.heightIn(min=52.dp),shape=MaterialTheme.shapes.medium){
            Icon(icon,null,Modifier.size(20.dp));Spacer(Modifier.width(6.dp));Text(label,fontWeight=FontWeight.SemiBold)
        }
    }else{
        OutlinedButton(onClick=onClick,enabled=enabled,modifier=modifier.heightIn(min=48.dp),shape=MaterialTheme.shapes.medium){
            Icon(icon,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text(label)
        }
    }
}
@Composable internal fun NexusConnection(connected:Boolean,arabic:Boolean){
    val c=if(connected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.copy(alpha=.09f)).padding(10.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(c))
        Spacer(Modifier.width(8.dp))
        Text(if(connected){if(arabic)"جسر Termux متصل" else "Termux bridge connected"}else{if(arabic)"جسر Termux غير متصل" else "Termux bridge disconnected"},color=c,style=MaterialTheme.typography.labelMedium)
    }
}
@Composable internal fun NexusHeaderAction(icon:ImageVector,label:String,onClick:()->Unit){
    Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surface.copy(alpha=.90f),
        border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
        IconButton(onClick=onClick){Icon(icon,label,tint=MaterialTheme.colorScheme.onSurface)}
    }
}
