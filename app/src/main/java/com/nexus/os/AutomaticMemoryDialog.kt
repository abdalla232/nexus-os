package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun AutomaticMemoryDialog(
    arabic:Boolean, currentDraft:String, candidate:MemorySuggestion?,
    canInsert:Boolean, insert:(String)->Boolean, close:()->Unit
){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val context=LocalContext.current.applicationContext
    val store=remember(context){ProjectMemoryStore(context)}
    val scope=rememberCoroutineScope()
    var rows by remember{mutableStateOf<List<ProjectFact>>(emptyList())}
    var ready by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(true)}
    var workspace by rememberSaveable{mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    var saved by remember{mutableStateOf(false)}
    var note by remember(candidate){mutableStateOf(candidate?.text.orEmpty())}
    var kind by remember(candidate){mutableStateOf(candidate?.kind?:"FACT")}
    var expanded by remember{mutableStateOf(false)}
    val spaces=remember(rows){rows.map{it.workspace}.distinct().sorted()}
    val ranked=remember(rows,workspace,currentDraft){AutomaticMemoryRules.relevant(rows,workspace,currentDraft)}
    var selected by remember(ranked){mutableStateOf(ranked.map{it.id}.toSet())}
    val preview=remember(rows,workspace,selected){ProjectMemoryRules.context(rows,workspace,selected)}
    val duplicate=remember(rows,workspace,note){AutomaticMemoryRules.duplicate(rows,workspace,note)}
    val valid=ProjectMemoryRules.validWorkspace(workspace)
    LaunchedEffect(store){
        try{rows=withContext(Dispatchers.IO){store.load()};ready=true}
        catch(e:CancellationException){throw e}
        catch(_:Exception){error=tr("تعذر قراءة الذاكرة؛ لم تُعدّل البيانات.","Memory unavailable; no data was changed.")}
        finally{busy=false}
    }
    AlertDialog(
        onDismissRequest={if(!busy)close()},
        title={Text(tr("الذاكرة الذكية","Smart memory"))},
        text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(tr("اختر المشروع أولاً. الاقتراحات محلية ولا تُحفظ أو تُرسل تلقائياً.","Select the workspace first. Suggestions are local; nothing is saved or sent automatically."),style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(workspace,{workspace=it.take(40);saved=false},singleLine=true,enabled=!busy,label={Text(tr("المشروع","Workspace"))},modifier=Modifier.fillMaxWidth())
                if(spaces.isNotEmpty()){
                    Box{
                        TextButton(enabled=!busy,onClick={expanded=true}){Text(tr("اختيار مشروع موجود","Choose saved workspace"))}
                        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
                            spaces.forEach{item->DropdownMenuItem(text={Text(item)},onClick={workspace=item;saved=false;expanded=false})}
                        }
                    }
                }
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                if(ready&&valid&&candidate!=null){
                    Text(tr("اقتراح حفظ من رسالتك السابقة","Save suggestion from your last message"),style=MaterialTheme.typography.titleSmall)
                    OutlinedTextField(note,{note=it.take(ProjectMemoryRules.MAX_TEXT);saved=false},enabled=!busy,label={Text(tr("راجع المعلومة","Review fact"))},modifier=Modifier.fillMaxWidth())
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        var kindsOpen by remember{mutableStateOf(false)}
                        Box{
                            TextButton(enabled=!busy,onClick={kindsOpen=true}){Text(kind)}
                            DropdownMenu(expanded=kindsOpen,onDismissRequest={kindsOpen=false}){
                                ProjectMemoryRules.kinds.forEach{k->DropdownMenuItem(text={Text(k)},onClick={kind=k;kindsOpen=false})}
                            }
                        }
                    }
                    val sensitive=AutomaticMemoryRules.looksSensitive(note)
                    if(sensitive)Text(tr("قد يحتوي النص أسراراً؛ الحفظ موقوف.","Possible secret detected; saving blocked."),color=MaterialTheme.colorScheme.error)
                    if(duplicate)Text(tr("المعلومة موجودة في هذا المشروع.","Already saved in this workspace."),style=MaterialTheme.typography.bodySmall)
                    Button(enabled=!busy&&!saved&&!duplicate&&!sensitive&&note.isNotBlank()&&rows.size<ProjectMemoryRules.MAX_FACTS,onClick={
                        val fact=store.fact(workspace,kind,note)
                        if(ProjectMemoryRules.validFact(fact)){
                            val expected=rows
                            val next=expected+fact
                            busy=true;error=""
                            scope.launch{
                                try{withContext(Dispatchers.IO){store.save(expected,next)};rows=next;saved=true}
                                catch(e:CancellationException){throw e}
                                catch(_:Exception){ready=false;error=tr("تعذر تأكيد الحفظ؛ أعد فتح الذاكرة.","Save not confirmed; reopen memory.")}
                                finally{busy=false}
                            }
                        }
                    }){Text(if(saved)tr("تم الحفظ","Saved")else tr("اعتماد وحفظ","Approve and save"))}
                    HorizontalDivider()
                }
                if(ready&&valid){
                    Text(tr("السياق المقترح للمسودة","Suggested draft context"),style=MaterialTheme.typography.titleSmall)
                    if(currentDraft.isBlank())Text(tr("اكتب سؤالاً في المحادثة أولاً للاسترجاع.","Write a chat question first to retrieve context."),style=MaterialTheme.typography.bodySmall)
                    else if(ranked.isEmpty())Text(tr("لا توجد ذاكرة مطابقة في هذا المشروع.","No relevant memory in this workspace."),style=MaterialTheme.typography.bodySmall)
                    ranked.forEach{fact->
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(checked=fact.id in selected,enabled=!busy,onCheckedChange={checked->selected=if(checked)selected+fact.id else selected-fact.id})
                            Text(fact.text,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                        }
                    }
                    if(preview.isNotBlank()){
                        Text(tr("النص الذي سيضاف إلى مسودتك (قد يصل إلى مزود النموذج عند إرسالها):","Exact text to append to your draft (may reach the model provider when sent):"),style=MaterialTheme.typography.labelMedium)
                        Text(preview,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton={TextButton(enabled=ready&&!busy&&canInsert&&AutomaticMemoryRules.appendContext(currentDraft,preview)!=null,onClick={
            val next=AutomaticMemoryRules.appendContext(currentDraft,preview)
            if(next!=null&&insert(next))close() else error=tr("تغيرت المسودة أو لم تعد جاهزة؛ أعد فتح الذاكرة.","Draft changed or is unavailable; reopen memory.")
        }){Text(tr("إضافة السياق","Append context"))}},
        dismissButton={TextButton(enabled=!busy,onClick=close){Text(tr("إغلاق","Close"))}}
    )
}
