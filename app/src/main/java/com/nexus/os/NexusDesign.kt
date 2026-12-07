package com.nexus.os

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun nexusColors(dark: Boolean, accent: Int): ColorScheme {
    val primary = Color(if (dark) ExperienceDarkAccents[accent] else ExperienceAccents[accent])
    val background = Color(if (dark) 0xff111018 else 0xfff1eff6)
    val foreground = Color(if (dark) 0xfff4f0fa else 0xff211d2b)
    val surface = Color(if (dark) 0xff1d1b27 else 0xfffcfaff)
    val variant = Color(if (dark) 0xff2b2838 else 0xffeae5f2)
    val container = lerp(surface, primary, if (dark) .19f else .12f)
    return if (dark) darkColorScheme(
        primary = primary, onPrimary = Color(0xff211733), primaryContainer = container, onPrimaryContainer = foreground,
        secondary = Color(0xffd4c3e8), onSecondary = Color(0xff30263d),
        secondaryContainer = variant, onSecondaryContainer = foreground,
        tertiary = Color(0xff87d9bb), onTertiary = Color(0xff102f28),
        error = Color(0xffffa4b0), onError = Color(0xff4a1423),
        errorContainer = Color(0xff482533), onErrorContainer = Color(0xffffdce3),
        background = background, onBackground = foreground, surface = surface, onSurface = foreground,
        surfaceVariant = variant, onSurfaceVariant = Color(0xffc7bed2),
        surfaceContainer = surface, surfaceContainerLow = Color(0xff191722), surfaceContainerHigh = variant,
        surfaceContainerHighest = Color(0xff373245), surfaceContainerLowest = background,
        outline = Color(0xff9a8da9), outlineVariant = Color(0xff463d55),
    ) else lightColorScheme(
        primary = primary, onPrimary = Color.White, primaryContainer = container, onPrimaryContainer = foreground,
        secondary = Color(0xff655277), onSecondary = Color.White,
        secondaryContainer = variant, onSecondaryContainer = foreground,
        tertiary = Color(0xff246652), onTertiary = Color.White,
        background = background, onBackground = foreground, surface = surface, onSurface = foreground,
        surfaceVariant = variant, onSurfaceVariant = Color(0xff594f66),
        surfaceContainer = surface, surfaceContainerLow = lerp(surface, background, .5f), surfaceContainerHigh = variant,
        outline = Color(0xff7c708b), outlineVariant = Color(0xffd3c9df),
    )
}
internal val NexusShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp),
)
internal val NexusTypography=Typography().let{base->base.copy(
    headlineLarge=base.headlineLarge.copy(fontSize=32.sp,fontWeight=FontWeight.Bold),
    headlineMedium=base.headlineMedium.copy(fontSize=26.sp,fontWeight=FontWeight.Bold),
    headlineSmall=base.headlineSmall.copy(fontSize=22.sp,fontWeight=FontWeight.SemiBold),
    titleLarge=base.titleLarge.copy(fontSize=19.sp,fontWeight=FontWeight.SemiBold),
    titleMedium=base.titleMedium.copy(fontSize=16.sp,fontWeight=FontWeight.SemiBold),
    bodyMedium=base.bodyMedium.copy(lineHeight=21.sp),
    bodySmall=base.bodySmall.copy(lineHeight=18.sp),
    labelMedium=base.labelMedium.copy(fontWeight=FontWeight.Medium))}
internal fun moduleTint(id:String):Color=when(id){
    "ai"->Color(0xff67b9ff);"terminal","tools"->Color(0xff98b7cf);"files","library"->Color(0xffe6bd77)
    "gmgn","trading","paper","auto","shrine"->Color(0xff18e5a5);"forge","scripts","skills"->Color(0xff9caaff)
    "guardian","recovery"->Color(0xff72cfbd);"tasks","activity","jobs"->Color(0xffd0a6ce)
    else->Color(0xff93adba)
}
@Composable internal fun ModuleIcon(id:String,icon:ImageVector,modifier:Modifier=Modifier){
    val tint=moduleTint(id)
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(listOf(tint.copy(alpha=.20f),tint.copy(alpha=.07f)))),contentAlignment=Alignment.Center){
        Icon(icon,null,tint=lerp(MaterialTheme.colorScheme.onSurface,tint,.65f),modifier=Modifier.size(24.dp))
    }
}
@Composable internal fun NexusSection(title:String,subtitle:String?=null){
    Row(Modifier.fillMaxWidth().padding(top=10.dp,bottom=3.dp),verticalAlignment=Alignment.CenterVertically){
        Text(title,style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f),color=MaterialTheme.colorScheme.onBackground)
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
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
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
    Surface(Modifier.fillMaxWidth().padding(top=6.dp,bottom=5.dp),shape=RoundedCornerShape(18.dp),color=MaterialTheme.colorScheme.surface,
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant),shadowElevation=0.dp,tonalElevation=0.dp){
        Row(Modifier.fillMaxWidth().selectableGroup().padding(4.dp),horizontalArrangement=Arrangement.spacedBy(2.dp)){
            entries.forEach{(id,title,icon)->
                val active=screen==id||(id=="gmgn"&&screen in listOf("trading","paper","auto","shrine"))
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if(active)MaterialTheme.colorScheme.primary.copy(alpha=.11f) else Color.Transparent).selectable(selected=active,role=Role.Tab,onClick={open(id)}).heightIn(min=56.dp).padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    Box(Modifier.width(42.dp).height(28.dp).clip(RoundedCornerShape(14.dp)).background(if(active)MaterialTheme.colorScheme.primaryContainer else Color.Transparent),contentAlignment=Alignment.Center){
                        Icon(icon,null,Modifier.size(22.dp),tint=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(title,style=MaterialTheme.typography.labelSmall,maxLines=1,color=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable internal fun NexusGlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val glass = remember(colors.surfaceContainerHigh, colors.surface) {
        Brush.linearGradient(listOf(lerp(colors.surface, colors.surfaceContainerHigh, .48f), colors.surface))
    }
    Surface(modifier, shape = MaterialTheme.shapes.large,
        color = colors.surface, contentColor = colors.onSurface, border = BorderStroke(1.dp, colors.outlineVariant)) {
        Column(Modifier.background(glass), content = content)
    }
}

@Composable internal fun NexusStatus(text: String, modifier: Modifier = Modifier, loading: Boolean = false, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val color = if (error) colors.error else colors.onSurfaceVariant
    Row(modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
        .background(if (error) colors.errorContainer.copy(alpha = .55f) else colors.surfaceVariant.copy(alpha = .6f))
        .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        else Icon(if (error) Icons.Outlined.WarningAmber else Icons.Outlined.Info, null, Modifier.size(16.dp), tint = color)
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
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
        border=BorderStroke(1.dp,MaterialTheme.colorScheme.outlineVariant)){
        IconButton(onClick=onClick){Icon(icon,label,tint=MaterialTheme.colorScheme.onSurface)}
    }
}
