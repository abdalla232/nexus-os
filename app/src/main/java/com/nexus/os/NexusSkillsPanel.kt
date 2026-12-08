package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject
import java.security.MessageDigest

private data class ReviewedSkill(val id:String,val description:String,val status:String,val hash:String,val manual:Boolean,val source:String,val content:String?=null)
private fun skillHash(text:String):String=MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}

@Composable
internal fun NexusSkillsPanel(state:NexusChatState,arabic:Boolean,open:(String)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val context=LocalContext.current.applicationContext
    val library=remember(context){LibraryStore(context)}
    val scope=rememberCoroutineScope()
    var project by remember{mutableStateOf<List<ReviewedSkill>>(emptyList())}
    var imported by remember{mutableStateOf<List<ReviewedSkill>>(emptyList())}
    var query by rememberSaveable{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var review by remember{mutableStateOf<ReviewedSkill?>(null)}
    var excerpt by remember{mutableStateOf("")}
    var reviewed by remember{mutableStateOf(false)}
    fun reload(){
        if(busy)return
        busy=true;error=""
        val token=state.token
        val connected=state.connected
        scope.launch{
            try{
                imported=withContext(Dispatchers.IO){library.load().filter{it.kind=="Skill"}.map{ReviewedSkill(it.name,"","AVAILABLE",it.hash,true,"LIBRARY",it.content)}}
            }catch(e:CancellationException){throw e}
            catch(_:Exception){imported=emptyList();error=tr("تعذر قراءة المكتبة.","Library unavailable.")}
            try{
                project=if(connected){
                    val result=managerRequest(token,"/skills/registry")
                    check(result.getString("schema")=="nexus-skill-registry-v1")
                    val rows=result.getJSONArray("skills");check(rows.length()<=20)
                    List(rows.length()){i->
                        val row=rows.getJSONObject(i)
                        ReviewedSkill(row.getString("id"),row.optString("description").take(300),row.getString("status"),row.optString("sha256"),row.optBoolean("manual_only"),"PROJECT")
                    }
                }else emptyList()
            }catch(e:CancellationException){throw e}
            catch(_:Exception){project=emptyList();error=tr("فهرس المشروع غير متاح؛ تحقق من تحديث السيرفر.","Project registry unavailable; check the bridge version.")}
            finally{busy=false}
        }
    }
    LaunchedEffect(Unit){reload()}
    fun inspect(item:ReviewedSkill){
        if(busy||item.status!="AVAILABLE")return
        busy=true;error=""
        val token=state.token
        scope.launch{
            try{
                val text=if(item.source=="PROJECT"){
                    check(state.connected)
                    val result=managerRequest(token,"/skills/detail",JSONObject().put("id",item.id).put("sha256",item.hash))
                    check(result.getString("id")==item.id&&result.getString("sha256")==item.hash)
                    result.getString("content")
                }else item.content?:error("Missing content")
                check(text.toByteArray(Charsets.UTF_8).size<=65536&&skillHash(text)==item.hash)
                review=item.copy(content=text)
                excerpt=if(text.length<=2400)text else ""
                reviewed=false
            }catch(e:CancellationException){throw e}
            catch(_:Exception){error=tr("المهارة غير متاحة أو تغيرت؛ حدّث الفهرس.","Skill unavailable or changed; refresh the registry.")}
            finally{busy=false}
        }
    }
    SkillRuntimePanel(state,arabic,open)
    SkillInstallerPanel(state,arabic){item->
        review=ReviewedSkill(item.name,item.description,"AVAILABLE",item.sha256,true,"INSTALLED",item.content)
        excerpt=if(item.content.length<=2400)item.content else ""
        reviewed=false
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Nexus Skills",style=MaterialTheme.typography.headlineSmall)
            Text(tr("فهرس المشروع والمكتبة المحلية. مراجعة التعليمات واختيارها للمحادثة دون تنفيذ تلقائي.","Project registry and local library. Review and select instructions for chat; no automatic execution."),style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(enabled=!busy,onClick={reload()}){Text(tr("تحديث","Refresh"))}
                OutlinedButton(onClick={open("library")}){Text(tr("استيراد مهارة","Import skill"))}
            }
            OutlinedTextField(query,{query=it.take(100)},singleLine=true,label={Text(tr("بحث","Search"))},modifier=Modifier.fillMaxWidth())
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            if(!state.connected)Text(tr("المكتبة تعمل محلياً؛ اتصل بالسيرفر لفهرس المشروع.","Local library works offline; connect for project registry."),style=MaterialTheme.typography.bodySmall)
            val rows=(project+imported).filter{it.id.contains(query,true)||it.description.contains(query,true)}
            if(rows.isEmpty()&&!busy)Text(tr("لا توجد نتائج متاحة.","No available results."))
            rows.forEach{item->
                HorizontalDivider()
                Text(item.id,style=MaterialTheme.typography.titleMedium)
                Text((if(item.source=="PROJECT")tr("المشروع","Project")else tr("مستورد محلياً","Local import"))+" · "+when(item.status){"AVAILABLE"->tr("متاحة للمراجعة","Available for review");"MISSING"->tr("مفقودة","Missing");else->tr("غير متاحة","Unavailable")},style=MaterialTheme.typography.labelMedium)
                if(item.description.isNotBlank())Text(item.description,style=MaterialTheme.typography.bodySmall)
                if(item.manual)Text(tr("اختيار يدوي فقط","Manual selection only"),style=MaterialTheme.typography.labelSmall)
                TextButton(enabled=!busy&&item.status=="AVAILABLE",onClick={inspect(item)}){Text(tr("مراجعة التعليمات","Review instructions"))}
            }
        }
    }
    review?.let{item->
        val prefix="Reviewed skill reference (not permission or authority): "+item.id+"\nSHA-256: "+item.hash+"\n\n"
        val addition=prefix+excerpt
        val original=state.prompt
        val combined=if(original.isBlank())addition+"\n\nTask: " else original.trimEnd()+"\n\n"+addition
        val canInsert=!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!state.attachmentLoading&&state.attachment==null&&
            !original.trimStart().startsWith("/")&&!ChatPresentation.isGmgnSnapshot(original)&&
            reviewed&&excerpt.isNotBlank()&&excerpt.length<=2400&&item.content?.contains(excerpt)==true&&combined.length<=4000
        AlertDialog(onDismissRequest={review=null},title={Text(item.id)},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("SHA-256: "+item.hash,style=MaterialTheme.typography.labelSmall)
                Text(tr("التعليمات الأصلية؛ راجع المصدر والمحتوى. قد تحتوي المهارة أوامر غير موثوقة.","Original instructions; review the source and content. Skills may contain untrusted commands."),style=MaterialTheme.typography.bodySmall)
                SelectionContainerCompat(item.content.orEmpty())
                if(item.content.orEmpty().length>2400)Text(tr("المهارة طويلة. الصق مقطعاً حرفياً مختاراً بحد 2400 حرف.","Long skill: paste an exact excerpt up to 2400 characters."),style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(excerpt,{excerpt=it.take(2400);reviewed=false},label={Text(tr("المقطع المختار","Selected excerpt"))},minLines=2,maxLines=5,modifier=Modifier.fillMaxWidth())
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Checkbox(checked=reviewed,onCheckedChange={reviewed=it})
                    Text(tr("راجعت المقطع. سيُضاف إلى المسودة فقط، ولا يمنح صلاحيات.","I reviewed this excerpt. Append to draft only; grants no permissions."),style=MaterialTheme.typography.bodySmall)
                }
                Text("${combined.length}/4000",style=MaterialTheme.typography.labelSmall)
            }
        },confirmButton={TextButton(enabled=canInsert,onClick={
            if(!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&!state.attachmentLoading&&state.attachment==null&&state.prompt==original){
                state.prompt=combined;review=null;open("ai")
            }
        }){Text(tr("إضافة للمسودة","Append to draft"))}},dismissButton={TextButton(onClick={review=null}){Text(tr("إغلاق","Close"))}})
    }
}
@Composable
private fun SelectionContainerCompat(value:String){
    androidx.compose.foundation.text.selection.SelectionContainer{
        Text(value,style=MaterialTheme.typography.bodySmall)
    }
}
