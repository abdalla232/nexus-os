package com.nexus.os

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun SkillInstallerPanel(state:NexusChatState,arabic:Boolean,onUse:(InstalledSkill)->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val context=LocalContext.current.applicationContext
    val store=remember(context){InstalledSkillStore(context)}
    val scope=rememberCoroutineScope()
    var rows by remember{mutableStateOf<List<InstalledSkill>>(emptyList())}
    var source by rememberSaveable{mutableStateOf(state.skillInstallUrl.orEmpty())}
    var ready by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    var preview by remember{mutableStateOf<InstalledSkill?>(null)}
    var approved by remember{mutableStateOf(false)}
    var deleting by remember{mutableStateOf<InstalledSkill?>(null)}
    var discovered by remember{mutableStateOf<List<Pair<String,String>>>(emptyList())}
    var discoveryNotice by remember{mutableStateOf("")}
    LaunchedEffect(state.skillInstallUrl){
        state.skillInstallUrl?.let{source=it;state.skillInstallUrl=null}
    }
    LaunchedEffect(store){
        try{rows=withContext(Dispatchers.IO){store.load()};ready=true}
        catch(e:CancellationException){throw e}
        catch(_:Exception){error=tr("تعذر قراءة المهارات المثبتة؛ لم تتغير البيانات.","Cannot read installed skills; data not replaced.")}
    }
    LaunchedEffect(ready,rows,state.skillSuggestedKey){
        val key=state.skillSuggestedKey
        if(ready&&key!=null){
            state.skillSuggestedKey=null
            val item=rows.firstOrNull{it.key==key&&it.enabled}
            if(item!=null)onUse(item)
            else error=tr("المهارة لم تعد متاحة للاختيار.","Suggested skill is no longer enabled.")
        }
    }
    fun save(next:List<InstalledSkill>,done:()->Unit){
        if(!ready||busy)return
        val expected=rows
        busy=true;error=""
        scope.launch{
            try{withContext(Dispatchers.IO){store.save(expected,next)};rows=next;done()}
            catch(e:CancellationException){throw e}
            catch(_:Exception){ready=false;error=tr("تعذر تأكيد الحفظ؛ أعد فتح المدير.","Save not confirmed; reopen manager.")}
            finally{busy=false}
        }
    }
    fun discover(){
        val url=source.trim()
        if(busy||!ready||!state.connected||state.busy||state.agentBusy||state.unresolvedTurn||!SkillInstallRules.isRepository(url))return
        busy=true;error="";discovered=emptyList();discoveryNotice=""
        val token=state.token
        scope.launch{
            try{
                val result=managerRequest(token,"/skills/discover",JSONObject().put("source",url),readTimeoutMs=25000)
                check(state.connected&&state.token==token)
                check(result.getString("schema")=="nexus-skill-discovery-v1"&&result.getString("repository")==url.trimEnd('/'))
                val commit=result.getString("commit");check(Regex("[0-9a-f]{40}").matches(commit))
                val entries=result.getJSONArray("skills");check(entries.length()<=30)
                discovered=List(entries.length()){i->
                    val row=entries.getJSONObject(i)
                    val path=row.getString("path");val link=row.getString("source")
                    check(link==url.trimEnd('/')+"/blob/"+commit+"/"+path&&SkillInstallRules.sourceKey(link)!=null)
                    path to link
                }
                discoveryNotice=tr("النتائج: ","Results: ")+discovered.size+" · "+commit.take(8)+
                    (if(result.getBoolean("partial"))tr(" · نتائج جزئية"," · Partial results")else "")+
                    (if(result.getInt("skipped")>0)tr(" · تم تخطي مسارات غير مدعومة"," · Unsupported paths skipped")else "")
            }catch(e:CancellationException){throw e}
            catch(_:Exception){error=tr("تعذر اكتشاف المهارات؛ تحقق من المستودع العام والاتصال وحدود GitHub.","Discovery failed; check public repository, connection and GitHub limits.")}
            finally{busy=false}
        }
    }
    fun fetch(){
        val url=source.trim()
        if(!ready||busy||!state.connected||state.busy||state.agentBusy||state.unresolvedTurn||SkillInstallRules.sourceKey(url)==null)return
        busy=true;error=""
        val token=state.token
        scope.launch{
            try{
                val item=withContext(Dispatchers.IO){
                    val result=managerRequest(token,"/skills/preview",JSONObject().put("source",url),readTimeoutMs=25000)
                    InstalledSkill.fromJson(result,preview=true).also{check(it.source==url)}
                }
                check(state.connected&&state.token==token)
                approved=false;preview=item
            }catch(e:CancellationException){throw e}
            catch(_:Exception){error=tr("تعذر جلب المهارة؛ تحقق من الرابط والسيرفر والاتصال.","Skill preview failed; check link, bridge and network.")}
            finally{busy=false}
        }
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(tr("تثبيت مهارة من GitHub","Install from GitHub"),style=MaterialTheme.typography.titleLarge)
            Text(tr("رابط مستودع GitHub عام أو رابط SKILL.md ثابت. اختر مهارة واحدة للمراجعة، دون تشغيل سكربتات.","Public GitHub repository or pinned SKILL.md link. Select one skill for review; no script execution."),style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(source,{source=it.take(1024);discovered=emptyList();discoveryNotice=""},label={Text(tr("رابط المهارة","Skill link"))},enabled=!busy,minLines=2,maxLines=3,modifier=Modifier.fillMaxWidth())
            if(source.isNotBlank()&&SkillInstallRules.sourceKey(source.trim())==null&&!SkillInstallRules.isRepository(source.trim()))Text(tr("افتح SKILL.md على GitHub واضغط y للحصول على رابط commit ثابت.","Open SKILL.md on GitHub and press y for the permanent commit link."),style=MaterialTheme.typography.bodySmall)
            Button(enabled=ready&&!busy&&state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn&&SkillInstallRules.sourceKey(source.trim())!=null,onClick={fetch()},modifier=Modifier.fillMaxWidth()){Text(tr("جلب ومعاينة","Fetch and review"))}
            if(SkillInstallRules.isRepository(source.trim()))Button(enabled=ready&&!busy&&state.connected&&!state.busy&&!state.agentBusy&&!state.unresolvedTurn,onClick={discover()},modifier=Modifier.fillMaxWidth()){Text(tr("اكتشاف المهارات","Discover skills"))}
            if(discoveryNotice.isNotBlank())Text(discoveryNotice,style=MaterialTheme.typography.labelMedium)
            discovered.forEach{(path,link)->
                OutlinedButton(enabled=!busy,onClick={source=link;discovered=emptyList();discoveryNotice=""},modifier=Modifier.fillMaxWidth()){Text(path,style=MaterialTheme.typography.bodySmall)}
            }
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            Text(tr("المهارات المعتمدة","Approved skills")+" · "+rows.size+"/12",style=MaterialTheme.typography.titleMedium)
            if(ready&&rows.isEmpty())Text(tr("لا توجد مهارات معتمدة بعد.","No approved skills yet."),style=MaterialTheme.typography.bodySmall)
            rows.forEach{item->
                HorizontalDivider()
                Text(item.name,style=MaterialTheme.typography.titleMedium)
                Text(item.description,style=MaterialTheme.typography.bodySmall)
                Text(item.source,style=MaterialTheme.typography.labelSmall)
                Text(item.sha256.take(16)+"… · "+tr("تعليمات فقط","Instructions only"),style=MaterialTheme.typography.labelSmall)
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(tr("متاحة للاختيار","Available for selection"),Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                    Switch(checked=item.enabled,enabled=ready&&!busy,onCheckedChange={enabled->save(rows.map{if(it.key==item.key)it.copy(enabled=enabled)else it}){}})
                }
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    TextButton(enabled=ready&&!busy&&item.enabled,onClick={onUse(item)}){Text(tr("استخدام","Use"))}
                    TextButton(enabled=ready&&!busy,onClick={source=item.source}){Text(tr("رابط الإصدار","Version link"))}
                    TextButton(enabled=ready&&!busy,onClick={deleting=item}){Text(tr("حذف","Delete"))}
                }
            }
        }
    }
    preview?.let{item->
        val prior=rows.firstOrNull{it.key==item.key}
        AlertDialog(onDismissRequest={if(!busy)preview=null},title={Text(if(prior==null)tr("مراجعة التثبيت","Review installation")else tr("مراجعة استبدال الإصدار","Review version replacement"))},text={
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(item.name,style=MaterialTheme.typography.titleMedium)
                Text(item.source,style=MaterialTheme.typography.labelSmall)
                Text("SHA-256: "+item.sha256,style=MaterialTheme.typography.labelSmall)
                if(prior!=null)Text(tr("الإصدار السابق: ","Previous version: ")+prior.sha256.take(16),style=MaterialTheme.typography.labelSmall)
                Text(tr("لا يتم تثبيت الملفات المساندة أو التبعيات. افحص الترخيص والمصدر؛ التعليمات غير موثوقة حتى تراجعها.","Supporting files and dependencies are not installed. Check license and source; instructions are untrusted until reviewed."),style=MaterialTheme.typography.bodySmall)
                SelectionContainer{Text(item.content,style=MaterialTheme.typography.bodySmall)}
                Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked=approved,enabled=!busy,onCheckedChange={approved=it})
                    Text(tr("راجعت المحتوى وأوافق على حفظ التعليمات فقط.","I reviewed the content and approve storing instructions only."),style=MaterialTheme.typography.bodySmall)
                }
            }
        },confirmButton={TextButton(enabled=ready&&!busy&&approved&&(prior!=null||rows.size<12),onClick={
            val next=if(prior==null)rows+item else rows.map{if(it.key==item.key)item.copy(enabled=it.enabled)else it}
            save(next){preview=null;approved=false}
        }){Text(tr("اعتماد وحفظ","Approve and save"))}},dismissButton={TextButton(enabled=!busy,onClick={preview=null}){Text(tr("إلغاء","Cancel"))}})
    }
    deleting?.let{item->
        AlertDialog(onDismissRequest={if(!busy)deleting=null},title={Text(tr("حذف المهارة؟","Delete skill?"))},text={Text(item.name)},confirmButton={
            TextButton(enabled=ready&&!busy,onClick={save(rows.filterNot{it.key==item.key}){deleting=null}}){Text(tr("حذف","Delete"))}
        },dismissButton={TextButton(enabled=!busy,onClick={deleting=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
