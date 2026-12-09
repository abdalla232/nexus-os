package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal data class WorkflowOption(val id:String,val title:String,val detail:String,val timeout:Int,val allowed:Boolean)

@Composable
internal fun WorkflowBuilderPanel(state:NexusChatState,arabic:Boolean,options:List<WorkflowOption>,ready:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    var expanded by remember(state.token){mutableStateOf(false)}
    var selected by remember(state.token){mutableStateOf<List<String>>(emptyList())}
    val supported=options.filter{it.id in setOf("python_check","tools_check","workspace_check","session_research","project_syntax_check","project_regression_check","build_environment_check")}
    val byId=supported.associateBy{it.id}
    val idle=ready&&state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!state.attachmentLoading&&state.attachment==null
    val timeout=selected.sumOf{byId[it]?.timeout?:0}
    val valid=selected.size in 2..3&&selected.distinct().size==selected.size&&selected.all{byId[it]?.allowed==true}&&timeout in 1..60
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("منشئ الخطط","Workflow Builder"),style=MaterialTheme.typography.titleMedium)
            Text(tr("رتّب مهام محلية ثم راجعها في المحادثة قبل الموافقة على تشغيلها.","Arrange local tasks, then review and approve in chat."),style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick={expanded=!expanded}){Text(if(expanded)tr("طي المنشئ","Collapse builder")else tr("إنشاء خطة","Create workflow"))}
            if(expanded){
                if(!ready)Text(tr("حدّث سجل الصلاحيات قبل الاختيار.","Refresh permission catalog before selecting."))
                for(option in supported){
                    if(option.id in selected)continue
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        Column(Modifier.weight(1f)){
                            Text(option.title,style=MaterialTheme.typography.bodyMedium)
                            Text(option.detail,style=MaterialTheme.typography.bodySmall)
                            Text(if(option.allowed)tr("مهلة: ","Timeout: ")+option.timeout+" s" else tr("الإذن غير متاح","Permission unavailable"),style=MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(enabled=idle&&option.allowed&&selected.size<3&&timeout+option.timeout<=60,onClick={selected=selected+option.id}){Text("+")}
                    }
                }
                HorizontalDivider()
                Text(tr("ترتيب التنفيذ","Execution order"),style=MaterialTheme.typography.titleSmall)
                if(selected.isEmpty())Text(tr("اختر مهمتين أو ثلاثاً.","Choose two or three tasks."),style=MaterialTheme.typography.bodySmall)
                selected.forEachIndexed{index,id->
                    Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.45f)){
                        Column(Modifier.padding(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Text((index+1).toString()+". "+(byId[id]?.title?:id))
                            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                TextButton(enabled=idle&&index>0,onClick={
                                    selected=selected.toMutableList().apply{val value=removeAt(index);add(index-1,value)}
                                }){Text("↑")}
                                TextButton(enabled=idle&&index<selected.lastIndex,onClick={
                                    selected=selected.toMutableList().apply{val value=removeAt(index);add(index+1,value)}
                                }){Text("↓")}
                                TextButton(enabled=idle,onClick={selected=selected.filterNot{it==id}}){Text(tr("إزالة","Remove"))}
                            }
                        }
                    }
                }
                Text(tr("مجموع مهل الخطوات: ","Declared step timeouts: ")+timeout+" / 60 s",style=MaterialTheme.typography.labelMedium)
                if(state.prompt.isNotBlank())Text(tr("احفظ مسودة المحادثة الحالية أو امسحها أولاً.","Keep or clear the existing chat draft first."),style=MaterialTheme.typography.bodySmall)
                Button(enabled=idle&&valid&&state.prompt.isBlank(),modifier=Modifier.fillMaxWidth(),onClick={
                    if(state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!state.attachmentLoading&&state.attachment==null&&state.prompt.isBlank()){
                        state.prompt="/workflow "+selected.joinToString(",")
                        open("ai")
                    }
                }){Text(tr("مراجعة الخطة في المحادثة","Review workflow in chat"))}
                Text(tr("لن تُرسل المسودة أو تُشغّل أي مهمة تلقائياً. شروط تشغيل المهام تُراجع عند الموافقة.","No automatic submission or execution. Runtime gates are checked at approval."),style=MaterialTheme.typography.bodySmall)
            }
        }
    }
}
