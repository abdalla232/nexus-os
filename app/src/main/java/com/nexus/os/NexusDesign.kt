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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun nexusColors(dark:Boolean,accent:Int):ColorScheme{
    // Neutral exchange-style surfaces; preserve the saved accent selection.
    val p=Color(if(dark)ExperienceDarkAccents[accent] else ExperienceAccents[accent])
    val bg=if(dark)Color(0xff0B1018) else Color(0xffF4F6F9)
    val fg=if(dark)Color(0xffE9EEF6) else Color(0xff111827)
    val surface=if(dark)Color(0xff121A26) else Color.White
    val variant=if(dark)Color(0xff1C2838) else Color(0xffE9EEF5)
    val container=lerp(surface,p,if(dark).17f else .10f)
    val muted=if(dark)Color(0xffA0AEC0) else Color(0xff536176)
    val border=if(dark)Color(0xff29384B) else Color(0xffDCE3ED)
    val onAccent=if(p.luminance()>.40f)Color(0xff08121C) else Color.White
    return if(dark)darkColorScheme(primary=p,onPrimary=onAccent,primaryContainer=container,onPrimaryContainer=fg,
        secondary=p,secondaryContainer=variant,onSecondaryContainer=fg,tertiary=Color(0xff38CBA0),onTertiary=Color(0xff06251A),
        background=bg,onBackground=fg,surface=surface,onSurface=fg,surfaceVariant=variant,onSurfaceVariant=muted,
        surfaceContainer=surface,surfaceContainerLow=lerp(surface,bg,.5f),surfaceContainerHigh=variant,
        surfaceContainerLowest=bg,surfaceContainerHighest=Color(0xff243247),
        error=Color(0xffFF7785),onError=Color(0xff381018),outline=muted,outlineVariant=border)
    else lightColorScheme(primary=p,onPrimary=onAccent,primaryContainer=container,onPrimaryContainer=fg,
        secondary=p,secondaryContainer=variant,onSecondaryContainer=fg,tertiary=Color(0xff087F5B),onTertiary=Color.White,
        background=bg,onBackground=fg,surface=surface,onSurface=fg,surfaceVariant=variant,onSurfaceVariant=muted,
        surfaceContainer=surface,surfaceContainerLow=lerp(surface,bg,.5f),surfaceContainerHigh=variant,
        surfaceContainerLowest=Color.White,surfaceContainerHighest=Color(0xffE2E9F2),
        error=Color(0xffB42340),onError=Color.White,outline=muted,outlineVariant=border)
}
internal val NexusShapes=Shapes(extraSmall=RoundedCornerShape(4.dp),small=RoundedCornerShape(8.dp),
    medium=RoundedCornerShape(12.dp),large=RoundedCornerShape(16.dp),extraLarge=RoundedCornerShape(20.dp))
internal val NexusTypography=Typography().let{base->base.copy(
    headlineLarge=base.headlineLarge.copy(fontSize=30.sp,lineHeight=36.sp,fontWeight=FontWeight.Bold),
    headlineMedium=base.headlineMedium.copy(fontSize=26.sp,lineHeight=32.sp,fontWeight=FontWeight.SemiBold),
    headlineSmall=base.headlineSmall.copy(fontSize=22.sp,lineHeight=28.sp,fontWeight=FontWeight.SemiBold),
    titleLarge=base.titleLarge.copy(fontSize=19.sp,lineHeight=25.sp,fontWeight=FontWeight.SemiBold),
    titleMedium=base.titleMedium.copy(fontSize=15.sp,lineHeight=22.sp,fontWeight=FontWeight.SemiBold),
    bodyMedium=base.bodyMedium.copy(lineHeight=21.sp),
    bodySmall=base.bodySmall.copy(lineHeight=17.sp),
    labelMedium=base.labelMedium.copy(fontWeight=FontWeight.Medium))}
internal fun moduleTint(id:String):Color=when(id){
    "ai"->Color(0xff7863bf);"terminal","tools"->Color(0xff4c667d);"files","library"->Color(0xff99652e)
    "gmgn","trading","paper","auto"->Color(0xff287c68);"forge","scripts","skills"->Color(0xff526fb3)
    "guardian","recovery"->Color(0xff8065a1);"tasks","activity","jobs"->Color(0xffa65e79)
    else->Color(0xff667488)
}
@Composable internal fun ModuleIcon(id:String,icon:ImageVector,modifier:Modifier=Modifier){
    val tint=MaterialTheme.colorScheme.primary
    Box(modifier.clip(MaterialTheme.shapes.small).background(tint.copy(alpha=.10f)),contentAlignment=Alignment.Center){
        Icon(icon,null,tint=tint,modifier=Modifier.size(22.dp))
    }
}
@Composable internal fun NexusSection(title:String,subtitle:String?=null){
    Row(Modifier.fillMaxWidth().padding(top=12.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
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
    Surface(onClick=onOpen,modifier=Modifier.fillMaxWidth().heightIn(min=64.dp),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surface,
        border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
        Row(Modifier.padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            ModuleIcon(id,icon,Modifier.size(40.dp))
            Column(Modifier.weight(1f)){
                Text(title,style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(subtitle,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}
@Composable internal fun NexusDock(screen:String,arabic:Boolean,open:(String)->Unit){
    fun tr(a:String,e:String)=if(arabic)a else e
    val entries=listOf(Triple("home",tr("الرئيسية","Home"),Icons.Outlined.Home),
        Triple("gmgn",tr("السوق","Market"),Icons.Outlined.ShowChart),
        Triple("auto",tr("التداول","Trade"),Icons.Outlined.AccountBalanceWallet),
        Triple("ai","Nexus AI",Icons.Outlined.SmartToy),
        Triple("apps",tr("المزيد","More"),Icons.Outlined.Apps))
    val colors=MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top=4.dp)){
        HorizontalDivider(color=colors.outlineVariant)
        Row(Modifier.fillMaxWidth().background(colors.background).padding(top=3.dp,bottom=2.dp)){
            entries.forEach{(id,title,icon)->
                val active=screen==id||(id=="gmgn"&&screen=="trading")||(id=="auto"&&screen=="paper")||
                    (id=="apps"&&screen !in listOf("home","gmgn","trading","auto","paper","ai"))
                Column(Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable{open(id)}
                    .heightIn(min=54.dp).padding(horizontal=2.dp,vertical=4.dp),
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Box(Modifier.width(24.dp).height(2.dp).clip(RoundedCornerShape(1.dp))
                        .background(if(active)colors.primary else Color.Transparent))
                    Icon(icon,title,Modifier.size(22.dp),tint=if(active)colors.primary else colors.onSurfaceVariant)
                    Text(title,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis,
                        color=if(active)colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable internal fun NexusMarketTabs(screen:String,arabic:Boolean,open:(String)->Unit){
    val entries=listOf("gmgn" to (if(arabic)"GMGN" else "GMGN"),
        "trading" to (if(arabic)"المتابعة" else "Watch"),
        "paper" to (if(arabic)"يدوي" else "Manual"),
        "auto" to (if(arabic)"تلقائي" else "Auto"))
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(bottom=6.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)){
        entries.forEach{(id,label)->
            val selected=id==screen
            Surface(onClick={open(id)},modifier=Modifier.weight(1f).heightIn(min=48.dp),
                shape=MaterialTheme.shapes.small,color=if(selected)colors.primaryContainer else colors.surface,
                border=androidx.compose.foundation.BorderStroke(1.dp,if(selected)colors.primary else colors.outlineVariant)){
                Box(Modifier.padding(horizontal=4.dp,vertical=8.dp),contentAlignment=Alignment.Center){
                    Text(label,style=MaterialTheme.typography.labelMedium,
                        color=if(selected)colors.primary else colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable internal fun NexusGlassCard(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){
    Card(modifier,shape=MaterialTheme.shapes.large,
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface),
        border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),
        elevation=CardDefaults.cardElevation(defaultElevation=0.dp),content=content)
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
    val c=if(connected)MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).background(c.copy(alpha=.09f)).padding(10.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(c))
        Spacer(Modifier.width(8.dp))
        Text(if(connected){if(arabic)"جسر Termux متصل" else "Termux bridge connected"}else{if(arabic)"جسر Termux غير متصل" else "Termux bridge disconnected"},color=c,style=MaterialTheme.typography.labelMedium)
    }
}
@Composable internal fun NexusHeaderAction(icon:ImageVector,label:String,onClick:()->Unit){
    Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surface,
        border=androidx.compose.foundation.BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
        IconButton(onClick=onClick){Icon(icon,label,tint=MaterialTheme.colorScheme.onSurface)}
    }
}
