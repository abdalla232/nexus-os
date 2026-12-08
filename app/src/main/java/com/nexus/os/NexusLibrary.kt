package com.nexus.os

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID

private const val MAX_CONTENT=32768
private const val MAX_ITEMS=12
internal data class LibraryItem(val id:String,val name:String,val kind:String,val content:String,val hash:String)
private fun digest(text:String)=MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
internal class LibraryStore(context:Context){
    private val prefs=context.getSharedPreferences("nexus_import_library_v1",Context.MODE_PRIVATE)
    fun load():List<LibraryItem>{
        val a=JSONArray(prefs.getString("items","[]")?:"[]")
        check(a.length()<=MAX_ITEMS)
        return List(a.length()){i->
            val j=a.getJSONObject(i)
            LibraryItem(j.getString("id"),j.getString("name"),j.getString("kind"),j.getString("content"),j.getString("hash")).also{
                check(it.kind in listOf("Python","Bash","Skill") && it.content.toByteArray(Charsets.UTF_8).size<=MAX_CONTENT && digest(it.content)==it.hash)
            }
        }
    }
    fun save(items:List<LibraryItem>){
        check(items.size<=MAX_ITEMS)
        val a=JSONArray()
        items.forEach{v->a.put(JSONObject().put("id",v.id).put("name",v.name).put("kind",v.kind).put("content",v.content).put("hash",v.hash))}
        check(prefs.edit().putString("items",a.toString()).commit()){"Unable to save library"}
    }
}

@Composable
internal fun NexusLibrary(arabic:Boolean){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val context=LocalContext.current
    val store=remember{LibraryStore(context.applicationContext)}
    val scope=rememberCoroutineScope()
    var items by remember{mutableStateOf<List<LibraryItem>>(emptyList())}
    var ready by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var name by remember{mutableStateOf("")}
    var kind by remember{mutableStateOf("Python")}
    var content by remember{mutableStateOf("")}
    var selected by remember{mutableStateOf<LibraryItem?>(null)}
    var remove by remember{mutableStateOf<LibraryItem?>(null)}
    var exportId by rememberSaveable{mutableStateOf<String?>(null)}
    var notice by remember{mutableStateOf("")}
    var exportReview by remember{mutableStateOf<LibraryItem?>(null)}
    LaunchedEffect(Unit){
        try{items=withContext(Dispatchers.IO){store.load()};ready=true}
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=tr("تعذر قراءة المكتبة. لن يتم استبدال بياناتها.","Unable to read library. Existing data will not be overwritten.")}
    }
    fun persist(next:List<LibraryItem>,onSaved:()->Unit={}){
        if(busy||!ready)return
        busy=true;error=""
        scope.launch{
            try{withContext(Dispatchers.IO){store.save(next)};items=next;onSaved()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"Save failed"}
            finally{busy=false}
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&!busy){
            busy=true;error=""
            scope.launch{
                try{
                    val text=withContext(Dispatchers.IO){
                        val bytes=ByteArrayOutputStream()
                        context.contentResolver.openInputStream(uri)?.use{stream->
                            val buf=ByteArray(4096)
                            while(true){
                                val n=stream.read(buf)
                                if(n<0)break
                                check(bytes.size()+n<=MAX_CONTENT){"File exceeds 32 KiB"}
                                bytes.write(buf,0,n)
                            }
                        }?:error("Unable to read document")
                        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString().also{
                            check(!it.contains('\u0000')){"Not a text file"}
                        }
                    }
                    content=text
                }catch(e:CancellationException){throw e}
                catch(e:Exception){error=e.message?:"Import failed"}
                finally{busy=false}
            }
        }
    }
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        val id=exportId
        exportId=null
        if(uri!=null&&id!=null){
            busy=true;error="";notice=""
            scope.launch{
                try{
                    withContext(Dispatchers.IO){
                        val item=store.load().firstOrNull{it.id==id}?:error("Item not found")
                        check(item.kind in listOf("Python","Bash") && digest(item.content)==item.hash)
                        val bytes=JSONObject().put("format","nexus-script-v1").put("name",item.name)
                            .put("kind",item.kind).put("content",item.content).put("sha256",item.hash)
                            .toString().toByteArray(Charsets.UTF_8)
                        context.contentResolver.openOutputStream(uri,"wt")?.use{it.write(bytes)}?:error("Cannot export document")
                    }
                    notice=tr("تم تصدير حزمة السكربت. شغّلها يدوياً في Termux بعد المراجعة.","Script bundle exported. Review and run manually in Termux.")
                }catch(e:CancellationException){throw e}
                catch(e:Exception){error=e.message?:"Export failed"}
                finally{busy=false}
            }
        }
    }
    Card(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text("Nexus Library",style=MaterialTheme.typography.headlineSmall)
            Text(tr("المكتبة محلية. تصدير السكربتات اختياري للتشغيل اليدوي في Termux؛ لا تنفيذ تلقائي أو إرسال للوكيل.","Local library. Optional script export for manual Termux execution; no automatic execution or AI transfer."))
            Text(tr("الحد: 12 عنصراً، 32 KiB لكل عنصر.","Limit: 12 items, 32 KiB each."),style=MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                listOf("Python","Bash","Skill").forEach{k->
                    FilterChip(selected=kind==k,onClick={kind=k},label={Text(k)},enabled=!busy)
                }
            }
            OutlinedTextField(name,{if(it.length<=64)name=it},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text(tr("الاسم","Name"))},enabled=!busy)
            OutlinedButton(onClick={picker.launch(arrayOf("*/*"))},enabled=ready&&!busy,modifier=Modifier.fillMaxWidth()){Text(tr("استيراد ملف نصي","Import text file"))}
            OutlinedTextField(content,{if(it.length<=MAX_CONTENT)content=it},modifier=Modifier.fillMaxWidth(),minLines=4,maxLines=8,label={Text(tr("المحتوى / الصق الكود أو SKILL.md","Content / paste code or SKILL.md"))},enabled=!busy)
            Button(onClick={
                val text=content
                if(text.toByteArray(Charsets.UTF_8).size>MAX_CONTENT||text.contains('\u0000')){
                    error=tr("المحتوى غير صالح أو يتجاوز الحد.","Invalid or oversized content.")
                }else{
                    val item=LibraryItem(UUID.randomUUID().toString(),name.trim(),kind,text,digest(text))
                    persist(listOf(item)+items){name="";content=""}
                }
            },enabled=ready&&!busy&&name.isNotBlank()&&content.isNotBlank()&&items.size<MAX_ITEMS,modifier=Modifier.fillMaxWidth()){Text(tr("حفظ للمراجعة","Save for review"))}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.primary)
            Text(tr("العناصر المحفوظة","Saved items")+" ("+items.size+"/"+MAX_ITEMS+")")
            items.forEach{item->
                HorizontalDivider()
                Text(item.name,style=MaterialTheme.typography.titleMedium)
                Text(item.kind+" · "+if(item.kind=="Skill")tr("للمراجعة فقط","Review only")else tr("تشغيل يدوي","Manual execution"))
                Text("SHA-256: "+item.hash.take(16)+"…",style=MaterialTheme.typography.labelSmall)
                Row{
                    TextButton(onClick={selected=item}){Text(tr("عرض","View"))}
                    if(item.kind!="Skill")TextButton(enabled=ready&&!busy&&exportId==null,onClick={exportReview=item}){Text(tr("تصدير","Export"))}
                    TextButton(enabled=!busy,onClick={remove=item}){Text(tr("حذف","Delete"))}
                }
            }
        }
    }
    exportReview?.let{item->
        AlertDialog(onDismissRequest={exportReview=null},title={Text(tr("تصدير السكربت","Export script"))},
            text={Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())){
                Text(tr("احفظ الحزمة في Downloads. ستتطلب موافقة ثانية في Termux. السكربت الموثوق فقط: يستطيع الوصول إلى ملفات Termux والشبكة بحسب صلاحيات التطبيق.","Save the bundle in Downloads. A second approval is required in Termux. Trusted scripts only: code can access Termux files and network under app permissions."))
                Spacer(Modifier.height(8.dp))
                Text(item.kind+" · "+item.name)
                Text("SHA-256: "+item.hash,style=MaterialTheme.typography.labelSmall)
                Text(item.content,fontFamily=FontFamily.Monospace)
            }},
            confirmButton={TextButton(onClick={exportReview=null;exportId=item.id;exporter.launch("Nexus-script-"+item.id.take(8)+".json")}){Text(tr("تصدير","Export"))}},
            dismissButton={TextButton(onClick={exportReview=null}){Text(tr("إلغاء","Cancel"))}})
    }
    selected?.let{item->AlertDialog(onDismissRequest={selected=null},title={Text(item.name)},text={
        Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())){
            Text("SHA-256: "+item.hash,style=MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(8.dp))
            Text(item.content,fontFamily=FontFamily.Monospace)
        }
    },confirmButton={TextButton(onClick={selected=null}){Text(tr("إغلاق","Close"))}})}
    remove?.let{item->AlertDialog(onDismissRequest={remove=null},title={Text(tr("حذف العنصر؟","Delete item?"))},text={Text(item.name)},confirmButton={TextButton(onClick={remove=null;persist(items.filterNot{it.id==item.id})}){Text(tr("حذف","Delete"))}},dismissButton={TextButton(onClick={remove=null}){Text(tr("إلغاء","Cancel"))}})}
}
