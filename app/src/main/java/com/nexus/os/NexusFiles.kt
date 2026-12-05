package com.nexus.os

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

private const val FILE_LIMIT=131072
private const val FILE_COUNT=80
internal fun validWorkspaceName(name:String):Boolean =
    name.length in 1..80 && name==name.trim() && !name.startsWith(".") &&
    !name.endsWith(".bak") && !name.endsWith(".new") &&
    name.none{it=='/'||it=='\\'||it.isISOControl()||Character.getType(it)==Character.FORMAT.toInt()}

private data class WorkspaceItem(val name:String,val bytes:Long)
private class WorkspaceStore(context:Context){
    private val root=File(context.filesDir.canonicalFile,"workspace-v1")
    private fun ready(){
        check(root.isDirectory||root.mkdirs()){"Workspace unavailable"}
        check(root.canonicalFile==root.absoluteFile){"Invalid workspace"}
    }
    private fun file(name:String):File{
        ready();require(validWorkspaceName(name)){"Invalid file name"}
        return File(root,name).also{check(it.canonicalFile==it.absoluteFile){"Invalid file"}}
    }
    fun list():List<WorkspaceItem>{
        ready()
        return root.listFiles().orEmpty().filter{validWorkspaceName(it.name)&&it.isFile&&it.canonicalFile==it.absoluteFile}
            .sortedBy{it.name.lowercase()}.take(FILE_COUNT).map{WorkspaceItem(it.name,it.length())}
    }
    fun read(name:String):String{
        val f=file(name);check(f.isFile){"File unavailable"}
        return AtomicFile(f).openRead().use{readUtf8(it)}
    }
    fun write(name:String,text:String,create:Boolean){
        val f=file(name);val bytes=text.toByteArray(Charsets.UTF_8)
        require(bytes.size<=FILE_LIMIT){"128 KiB limit"}
        if(create){check(!f.exists()&&!File(f.path+".bak").exists()&&!File(f.path+".new").exists()){"Name already exists"};check(list().size<FILE_COUNT){"Workspace full"}}
        else check(f.isFile){"File unavailable"}
        val atomic=AtomicFile(f);val stream=atomic.startWrite()
        try{stream.write(bytes);atomic.finishWrite(stream)}catch(e:Exception){atomic.failWrite(stream);throw e}
        check(read(name)==text){"Save could not be verified"}
    }
    fun copy(old:String,new:String){write(new,read(old),true)}
    fun rename(old:String,new:String){
        val a=file(old);val b=file(new)
        check(a.isFile&&!b.exists()&&!File(b.path+".bak").exists()&&!File(b.path+".new").exists()){"Name unavailable"}
        check(a.renameTo(b)){"Rename failed"}
    }
    fun remove(name:String){
        val f=file(name);check(f.isFile){"File unavailable"};AtomicFile(f).delete();check(!f.exists()){"Delete failed"}
    }
}
private fun readUtf8(input:InputStream):String{
    val out=ByteArrayOutputStream();val buf=ByteArray(4096)
    while(true){val n=input.read(buf);if(n<0)break;check(out.size()+n<=FILE_LIMIT){"128 KiB limit"};out.write(buf,0,n)}
    val value=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(out.toByteArray())).toString()
    require(!value.contains('\u0000')){"Binary files unsupported"}
    return value
}

@Composable
internal fun NexusFiles(arabic:Boolean,openAi:(String)->Boolean){
    fun tr(a:String,e:String)=if(arabic)a else e
    val context=LocalContext.current
    val store=remember{WorkspaceStore(context.applicationContext)}
    val scope=rememberCoroutineScope()
    var files by remember{mutableStateOf<List<WorkspaceItem>>(emptyList())}
    var query by remember{mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    var notice by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var selected by remember{mutableStateOf<String?>(null)}
    var editor by remember{mutableStateOf<String?>(null)}
    var original by remember{mutableStateOf("")}
    var draft by remember{mutableStateOf("")}
    var find by remember{mutableStateOf("")}
    var discard by remember{mutableStateOf(false)}
    var action by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("")}
    var imported by remember{mutableStateOf<String?>(null)}
    var exportText by remember{mutableStateOf<String?>(null)}
    suspend fun refresh(){files=withContext(Dispatchers.IO){store.list()}}
    fun work(block:suspend ()->Unit){
        if(busy)return
        busy=true;error="";notice=""
        scope.launch{
            try{block()}catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:tr("تعذرت العملية","Operation failed")}
            finally{busy=false}
        }
    }
    LaunchedEffect(Unit){try{refresh()}catch(e:CancellationException){throw e}catch(e:Exception){error=e.message?:"Workspace unavailable"}}
    val importPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->
        if(uri!=null)work{
            imported=withContext(Dispatchers.IO){context.contentResolver.openInputStream(uri)?.use{readUtf8(it)}?:error("Unable to read")}
            name="import.txt";action="import"
        }
    }
    val exportPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri:Uri?->
        val value=exportText;exportText=null
        if(uri!=null&&value!=null)work{
            withContext(Dispatchers.IO){context.contentResolver.openOutputStream(uri,"wt")?.use{it.write(value.toByteArray(Charsets.UTF_8))}?:error("Unable to export")}
            notice=tr("تم إرسال الملف إلى موفر المستندات","File written to document provider")
        }
    }
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("Nexus Files",style=MaterialTheme.typography.titleLarge)
            Text(tr("مساحة Nexus الخاصة · ملفات نصية حتى 128 KiB","Private Nexus workspace · text files up to 128 KiB"),style=MaterialTheme.typography.labelSmall)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Button(onClick={name="";action="create"},enabled=!busy,modifier=Modifier.weight(1f).heightIn(min=48.dp)){Icon(Icons.Outlined.Add,null);Text(tr("ملف جديد","New file"))}
                OutlinedButton(onClick={importPicker.launch(arrayOf("*/*"))},enabled=!busy,modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text(tr("استيراد","Import"))}
                IconButton(onClick={work{refresh()}},enabled=!busy){Icon(Icons.Outlined.Refresh,tr("تحديث","Refresh"))}
            }
            OutlinedTextField(query,{query=it.take(80)},singleLine=true,label={Text(tr("بحث بالاسم","Search name"))},modifier=Modifier.fillMaxWidth(),leadingIcon={Icon(Icons.Outlined.Search,null)})
            Text("${files.size} / $FILE_COUNT",style=MaterialTheme.typography.labelMedium)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary)
        }
    }
    val visible=files.filter{it.name.contains(query,ignoreCase=true)}
    if(visible.isEmpty())Text(tr("لا توجد ملفات مطابقة","No matching files"),style=MaterialTheme.typography.bodySmall)
    visible.forEach{item->
        key(item.name){
            Card(Modifier.fillMaxWidth()){
                Row(Modifier.padding(horizontal=10.dp,vertical=2.dp).heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically){
                    Icon(Icons.Outlined.Description,null,tint=MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)){
                        ConversationText(item.name,style=MaterialTheme.typography.titleSmall)
                        Text("${item.bytes} B",style=MaterialTheme.typography.labelSmall)
                    }
                    IconButton(enabled=!busy,onClick={work{
                        val text=withContext(Dispatchers.IO){store.read(item.name)}
                        original=text;draft=text;find="";editor=item.name
                    }}){Icon(Icons.Outlined.Edit,tr("تحرير","Edit"))}
                    IconButton(enabled=!busy,onClick={selected=item.name}){Icon(Icons.Outlined.MoreVert,tr("إجراءات الملف","File actions"))}
                }
            }
        }
    }
    selected?.let{old->
        if(action.isEmpty())AlertDialog(onDismissRequest={selected=null},title={ConversationText(old)},text={
            Column{
                TextButton(onClick={name=old;action="rename"}){Text(tr("إعادة تسمية","Rename"))}
                TextButton(onClick={name="copy-$old".take(80);action="copy"}){Text(tr("نسخ","Copy"))}
                TextButton(onClick={selected=null;work{
                    exportText=withContext(Dispatchers.IO){store.read(old)}
                    exportPicker.launch(old)
                }}){Text(tr("تصدير نسخة","Export copy"))}
                TextButton(onClick={action="delete"}){Text(tr("حذف","Delete"),color=MaterialTheme.colorScheme.error)}
            }
        },confirmButton={TextButton(onClick={selected=null}){Text(tr("إغلاق","Close"))}})
    }
    if(action in setOf("create","import","rename","copy","delete")){
        val op=action;val old=selected
        AlertDialog(onDismissRequest={action="";selected=null;imported=null},
            title={Text(when(op){"delete"->tr("حذف الملف؟","Delete file?");"rename"->tr("إعادة تسمية","Rename");"copy"->tr("نسخ الملف","Copy file");else->tr("اسم الملف","File name")})},
            text={if(op=="delete")Text(old.orEmpty())else OutlinedTextField(name,{name=it.take(80)},singleLine=true,label={Text(tr("الاسم مع الامتداد","Name with extension"))})},
            confirmButton={TextButton(enabled=!busy&&(op=="delete"||validWorkspaceName(name)),onClick={
                val dest=name;val value=imported;action="";selected=null;imported=null
                work{
                    withContext(Dispatchers.IO){when(op){
                        "delete"->store.remove(requireNotNull(old))
                        "rename"->store.rename(requireNotNull(old),dest)
                        "copy"->store.copy(requireNotNull(old),dest)
                        "import"->store.write(dest,requireNotNull(value),true)
                        else->store.write(dest,"",true)
                    }}
                    refresh();notice=tr("تمت العملية","Operation completed")
                }
            }){Text(tr("تأكيد","Confirm"))}},
            dismissButton={TextButton(onClick={action="";selected=null;imported=null}){Text(tr("إلغاء","Cancel"))}})
    }
    editor?.let{file->
        fun close(){if(draft!=original)discard=true else editor=null}
        ForgeReviewDialog(title=file,close={if(!busy)close()},footer={
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(enabled=!busy,onClick={close()},modifier=Modifier.weight(1f)){Text(tr("إغلاق","Close"))}
                Button(enabled=!busy&&draft!=original&&draft.toByteArray(Charsets.UTF_8).size<=FILE_LIMIT,onClick={val value=draft;work{
                    withContext(Dispatchers.IO){store.write(file,value,false)};original=value;refresh();notice=tr("تم الحفظ","Saved")
                }},modifier=Modifier.weight(1f)){Text(tr("حفظ","Save"))}
            }
        }){
            Text(tr("محرر نصوص وأكواد · لا تنفيذ تلقائي","Text and code editor · no automatic execution"),style=MaterialTheme.typography.labelSmall)
            Text("${draft.count{it=='\n'}+1} "+tr("سطر","lines")+" · ${draft.toByteArray(Charsets.UTF_8).size} B",style=MaterialTheme.typography.labelMedium)
            OutlinedTextField(find,{find=it.take(80)},singleLine=true,label={Text(tr("بحث داخل النص","Find in text"))},modifier=Modifier.fillMaxWidth())
            if(find.isNotBlank())Text(tr("عدد التطابقات: ","Matches: ")+Regex(Regex.escape(find),RegexOption.IGNORE_CASE).findAll(draft).count(),style=MaterialTheme.typography.labelSmall)
            OutlinedTextField(draft,{if(it.length<=FILE_LIMIT)draft=it},modifier=Modifier.fillMaxWidth().heightIn(min=180.dp,max=360.dp),
                textStyle=MaterialTheme.typography.bodyMedium.copy(fontFamily=FontFamily.Monospace,textDirection=TextDirection.ContentOrLtr),minLines=8)
            Text(tr("لا يُرسل النص حتى تضغط إرسال في المحادثة. لا تشارك أسراراً.","Text is not sent until you press Send. Do not share secrets."),style=MaterialTheme.typography.labelSmall)
            if(draft!=original)Text(tr("تغييرات غير محفوظة","Unsaved changes"),color=MaterialTheme.colorScheme.primary)
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary)
            OutlinedButton(enabled=!busy&&draft==original&&draft.length in 1..3000,onClick={if(openAi(draft))editor=null else error=tr("المساعد مشغول أو لديه مسودة غير مرسلة.","Agent busy or has an unsent draft.")},modifier=Modifier.fillMaxWidth()){
                Text(tr("تحضير طلب مراجعة للمساعد","Draft AI review request"))
            }
        }
    }
    if(discard)AlertDialog(onDismissRequest={discard=false},title={Text(tr("تجاهل التعديلات؟","Discard edits?"))},
        confirmButton={TextButton(onClick={discard=false;editor=null}){Text(tr("تجاهل","Discard"))}},
        dismissButton={TextButton(onClick={discard=false}){Text(tr("متابعة التحرير","Keep editing"))}})
}
