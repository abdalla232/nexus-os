package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun ProjectMemoryPanel(arabic:Boolean, canInsert:Boolean, insert:(String)->Boolean) {
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val context=LocalContext.current
    val store=remember(context){ProjectMemoryStore(context)}
    val scope=rememberCoroutineScope()
    var rows by remember{mutableStateOf<List<ProjectFact>>(emptyList())}
    var ready by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf("")}
    var workspace by rememberSaveable{mutableStateOf("Nexus OS")}
    var query by rememberSaveable{mutableStateOf("")}
    var selected by remember{mutableStateOf<Set<String>>(emptySet())}
    var editing by remember{mutableStateOf(false)}
    var editId by remember{mutableStateOf<String?>(null)}
    var kind by remember{mutableStateOf("FACT")}
    var draft by remember{mutableStateOf("")}
    var deleting by remember{mutableStateOf<ProjectFact?>(null)}
    var review by remember{mutableStateOf<String?>(null)}
    fun reload(){
        busy=true;ready=false;error=""
        scope.launch{
            try{rows=withContext(Dispatchers.IO){store.load()};ready=true;selected=emptySet()}
            catch(e:CancellationException){throw e}
            catch(_:Exception){error=tr("تعذر قراءة الذاكرة؛ لم تُستبدل البيانات","Memory read failed; data not replaced")}
            finally{busy=false}
        }
    }
    LaunchedEffect(store){reload()}
    fun save(next:List<ProjectFact>,done:()->Unit){
        if(!ready||busy)return
        val expected=rows
        busy=true;error=""
        scope.launch{
            try{
                withContext(Dispatchers.IO){store.save(expected,next)}
                rows=next;selected=selected.intersect(next.map{it.id}.toSet());done()
            }catch(e:CancellationException){throw e}
            catch(_:Exception){ready=false;error=tr("تعذر تأكيد الحفظ؛ أعد تحميل الذاكرة","Write not confirmed; reload memory")}
            finally{busy=false}
        }
    }
    fun label(value:String)=when(value){
        "FACT"->tr("معلومة","Fact")
        "DECISION"->tr("قرار","Decision")
        "LESSON"->tr("درس","Lesson")
        else->tr("تفضيل","Preference")
    }
    val valid=ProjectMemoryRules.validWorkspace(workspace)
    val matches=remember(rows,workspace,query){ProjectMemoryRules.search(rows,workspace,query)}
    val visible=matches.take(20)
    val preview=ProjectMemoryRules.context(rows,workspace,selected)
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Nexus Memory",style=MaterialTheme.typography.titleLarge)
            Text(tr("ذاكرة محلية يحررها المالك. لا تحفظ أسراراً؛ المحتوى غير مشفّر ولا يُرسل تلقائياً.","Owner-managed local memory. Do not store secrets; content is unencrypted and never sent automatically."),style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(workspace,{workspace=it.take(40);selected=emptySet();query=""},label={Text(tr("مساحة المشروع","Workspace"))},singleLine=true,modifier=Modifier.fillMaxWidth(),isError=!valid)
            val spaces=rows.map{it.workspace}.distinct().sorted()
            if(spaces.isNotEmpty()){
                var expanded by remember{mutableStateOf(false)}
                Box{
                    TextButton(onClick={expanded=true}){Text(tr("اختيار مشروع محفوظ","Choose saved workspace"))}
                    DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
                        spaces.forEach{space->DropdownMenuItem(text={Text(space)},onClick={workspace=space;selected=emptySet();query="";expanded=false})}
                    }
                }
            }
            Text(tr("عدد السجلات: ","Records: ")+rows.size+"/"+ProjectMemoryRules.MAX_FACTS,style=MaterialTheme.typography.labelMedium)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(!ready&&!busy)OutlinedButton(onClick={reload()}){Text(tr("إعادة تحميل","Reload"))}
            Button(enabled=ready&&!busy&&valid&&rows.size<ProjectMemoryRules.MAX_FACTS,onClick={editId=null;kind="FACT";draft="";editing=true},modifier=Modifier.fillMaxWidth()){Text(tr("إضافة ذاكرة","Add memory"))}
            OutlinedTextField(query,{query=it.take(100)},label={Text(tr("بحث في المشروع","Search workspace"))},singleLine=true,modifier=Modifier.fillMaxWidth())
            OutlinedButton(enabled=ready&&!busy&&canInsert&&preview.isNotBlank(),onClick={review=preview},modifier=Modifier.fillMaxWidth()){Text(tr("معاينة سياق Codex","Review Codex context")+" ("+selected.size+"/4)")}
        }
    }
    if(ready){
        if(matches.isEmpty())Text(tr("لا توجد سجلات مطابقة في هذا المشروع.","No matching records in this workspace."),style=MaterialTheme.typography.bodySmall)
        if(matches.size>20)Text(tr("أول 20 نتيجة؛ ضيّق البحث لعرض البقية.","First 20 results; narrow search for more."),style=MaterialTheme.typography.bodySmall)
        visible.forEach{fact->
            key(fact.id){
                NexusGlassCard(Modifier.fillMaxWidth()){
                    Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                            Checkbox(checked=fact.id in selected,enabled=!busy&&(fact.id in selected||selected.size<4),onCheckedChange={checked->selected=if(checked)selected+fact.id else selected-fact.id})
                            Text(label(fact.kind),Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                            IconButton(enabled=!busy,onClick={editId=fact.id;kind=fact.kind;draft=fact.text;editing=true}){Icon(Icons.Outlined.Edit,tr("تعديل","Edit"))}
                            IconButton(enabled=!busy,onClick={deleting=fact}){Icon(Icons.Outlined.Delete,tr("حذف","Delete"))}
                        }
                        Text(fact.text,style=MaterialTheme.typography.bodyMedium)
                        Text(tr("المصدر: المالك · ","Source: owner · ")+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(fact.updatedMs)),style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    if(editing)AlertDialog(onDismissRequest={if(!busy)editing=false},title={Text(tr("سجل ذاكرة","Memory record"))},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(workspace)
            ProjectMemoryRules.kinds.forEach{k->
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    RadioButton(selected=kind==k,onClick={kind=k},enabled=!busy)
                    Text(label(k))
                }
            }
            OutlinedTextField(draft,{draft=it.take(ProjectMemoryRules.MAX_TEXT)},label={Text(tr("المحتوى","Content"))},minLines=2,maxLines=5,modifier=Modifier.fillMaxWidth(),enabled=!busy)
            Text("${draft.length}/${ProjectMemoryRules.MAX_TEXT}",style=MaterialTheme.typography.labelSmall)
        }
    },confirmButton={TextButton(enabled=ready&&!busy&&valid&&draft.isNotBlank(),onClick={
        val f=store.fact(workspace,kind,draft,editId)
        if(ProjectMemoryRules.validFact(f)){
            val next=if(editId==null)rows+f else rows.map{if(it.id==editId)f else it}
            save(next){editing=false}
        }
    }){Text(tr("حفظ","Save"))}},dismissButton={TextButton(enabled=!busy,onClick={editing=false}){Text(tr("إلغاء","Cancel"))}})
    deleting?.let{fact->AlertDialog(onDismissRequest={if(!busy)deleting=null},title={Text(tr("حذف السجل؟","Delete record?"))},text={Text(fact.text,maxLines=4,overflow=TextOverflow.Ellipsis)},confirmButton={
        TextButton(enabled=!busy&&ready,onClick={save(rows.filterNot{it.id==fact.id}){deleting=null}}){Text(tr("حذف","Delete"))}
    },dismissButton={TextButton(enabled=!busy,onClick={deleting=null}){Text(tr("إلغاء","Cancel"))}})}
    review?.let{text->AlertDialog(onDismissRequest={review=null},title={Text(tr("سياق للمراجعة","Context preview"))},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("سيضاف هذا النص إلى مسودة فارغة في Codex فقط. راجعه قبل الإرسال؛ قد يصل إلى مزود النموذج عند الإرسال.","This text is inserted only into an empty Codex draft. Review before sending; it may reach the model provider when sent."),style=MaterialTheme.typography.bodySmall)
            Text(text,maxLines=12,overflow=TextOverflow.Ellipsis)
        }
    },confirmButton={TextButton(enabled=canInsert,onClick={if(insert(text))review=null else {review=null;error=tr("المسودة غير فارغة أو توجد مهمة نشطة","Draft is not empty or a task is active")}}){Text(tr("إضافة للمسودة","Insert into draft"))}},dismissButton={TextButton(onClick={review=null}){Text(tr("إلغاء","Cancel"))}})}
}
