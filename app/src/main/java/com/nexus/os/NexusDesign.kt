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
    val bg=if(dark)Color(0xff14151e) else Color(0xfff5f5fa)
    val fg=if(dark)Color(0xffeeeef6) else Color(0xff20212d)
    val surface=if(dark)Color(0xff1e202b) else Color(0xfffdfcff)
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
        outline=Color(0xff777b8a),outlineVariant=Color(0xffd9dce6))
}
internal val NexusShapes=Shapes(extraSmall=RoundedCornerShape(8.dp),small=RoundedCornerShape(12.dp),
    medium=RoundedCornerShape(16.dp),large=RoundedCornerShape(22.dp),extraLarge=RoundedCornerShape(28.dp))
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
    Column(Modifier.fillMaxWidth().padding(top=6.dp,bottom=2.dp)){
        Text(title,style=MaterialTheme.typography.titleMedium)
        if(subtitle!=null)Text(subtitle,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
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
    Surface(Modifier.fillMaxWidth().padding(top=5.dp,bottom=4.dp),shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface,
        border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),tonalElevation=2.dp){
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
