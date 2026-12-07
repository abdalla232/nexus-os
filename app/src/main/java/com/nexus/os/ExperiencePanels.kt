package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal val ExperienceAccents=listOf(0xff57428c,0xff315b87,0xff176c58,0xff8c506a)
internal val ExperienceDarkAccents=listOf(0xffc9b8ff,0xffa8d3ff,0xff9bdecb,0xfff6b6d0)
@Composable
internal fun ExperienceSettings(arabic:Boolean,accent:Int,compact:Boolean,showClock:Boolean,showWidgets:Boolean,
    onAccent:(Int)->Unit,onCompact:(Boolean)->Unit,onClock:(Boolean)->Unit,onWidgets:(Boolean)->Unit){
    fun tr(a:String,e:String)=if(arabic)a else e
    ModuleHeading("settings",tr("هوية الألوان","Color theme"),tr("معاينة الهوية الحالية","Current theme preview"),Icons.Outlined.Palette)
    ExperienceAccents.chunked(2).forEachIndexed{line,colors->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            colors.forEachIndexed{column,c->
                val i=line*2+column
                FilterChip(selected=accent==i,onClick={onAccent(i)},label={Text(listOf(tr("بنفسجي","Violet"),tr("أزرق","Blue"),tr("أخضر","Green"),tr("وردي","Rose"))[i])},
                    leadingIcon={Icon(Icons.Outlined.Circle,null,tint=Color(c),modifier=Modifier.size(14.dp))},modifier=Modifier.weight(1f))
            }
        }
    }
    HorizontalDivider()
    Text(tr("تخطيط الرئيسية","Home layout"),style=MaterialTheme.typography.titleMedium)
    listOf(Triple(tr("عرض مضغوط","Compact layout"),compact,onCompact),Triple(tr("ساعة الرئيسية","Home clock"),showClock,onClock),Triple(tr("ويدجت الرئيسية","Home widgets"),showWidgets,onWidgets)).forEach{(title,value,change)->
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(title,Modifier.weight(1f));Switch(value,change)}
    }
    Text(tr("تفضيلات المظهر محلية؛ النسخ الاحتياطي القديم لا يشمل الخيارات الجديدة.","Appearance preferences are local; the existing backup excludes new options."),style=MaterialTheme.typography.labelSmall)
}

@Composable
internal fun NexusActivityCenter(bridge:NexusChatState,arabic:Boolean,openTasks:Int,doneTasks:Int,open:(String)->Unit){
    fun tr(a:String,e:String)=if(arabic)a else e
    NexusGlassCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        ModuleHeading("activity",tr("مركز النشاط","Activity center"),tr("ملخص العمليات والمهام","Operations and tasks"),Icons.Outlined.Notifications)
        NexusConnection(bridge.connected, arabic)
        ListItem(headlineContent={Text(tr("حالة الوكيل","Agent status"))},supportingContent={Text(if(bridge.busy||bridge.agentBusy)tr("عملية جارية","Operation active") else if(bridge.connected)tr("متصل","Connected") else tr("غير متصل","Disconnected"))},leadingContent={Icon(Icons.Outlined.SmartToy,null)},trailingContent={TextButton(onClick={open("ai")}){Text(tr("فتح","Open"))}})
        if(bridge.error.isNotBlank())NexusStatus(bridge.error.take(240),error=true)
        HorizontalDivider()
        ListItem(headlineContent={Text(tr("مهامي","My tasks"))},supportingContent={Text(tr("متبقية: ","Open: ")+openTasks+" · "+tr("مكتملة: ","Done: ")+doneTasks)},leadingContent={Icon(Icons.Outlined.Checklist,null)},trailingContent={TextButton(onClick={open("tasks")}){Text(tr("فتح","Open"))}})
        HorizontalDivider()
        OutlinedButton(onClick={open("jobs")},modifier=Modifier.fillMaxWidth()){Text(tr("سجل العمليات والنتائج","Job history and results"))}
        OutlinedButton(onClick={open("skills")},modifier=Modifier.fillMaxWidth()){Text(tr("المهارات المتاحة","Available skills"))}
        OutlinedButton(onClick={open("system")},modifier=Modifier.fillMaxWidth()){Text(tr("موارد الجهاز","Device resources"))}
    }}
}
