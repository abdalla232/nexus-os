package com.nexus.os

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

@Composable
internal fun RecoveryPanel(state:NexusChatState,arabic:Boolean,onRestored:()->Unit){
    fun tr(ar:String,en:String)=if(arabic)ar else en
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf("")}
    var error by remember{mutableStateOf("")}
    var snapshot by remember{mutableStateOf<RecoveryData.Snapshot?>(null)}
    var exportPending by remember{mutableStateOf<RecoveryData.Snapshot?>(null)}
    var exportConfirm by remember{mutableStateOf(false)}
    var confirm by remember{mutableStateOf<String?>(null)}
    var exportedCurrent by remember{mutableStateOf<String?>(null)}
    val idle=!state.busy&&!state.agentBusy
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
        val pending=exportPending
        exportPending=null
        if(uri!=null&&pending!=null){
            busy=true;error="";message=""
            scope.launch{
                try{
                    withContext(Dispatchers.IO){
                        val bytes=pending.json().toByteArray(Charsets.UTF_8)
                        context.contentResolver.openOutputStream(uri,"wt")?.use{it.write(bytes)}?:error("Cannot write backup")
                        // Reopen the chosen document and verify the complete exported bytes.
                        val verified=context.contentResolver.openInputStream(uri)?.use{input->
                            val output=ByteArrayOutputStream()
                            val buf=ByteArray(8192)
                            while(true){
                                val n=input.read(buf);if(n<0)break
                                check(output.size()+n<=RecoveryData.MAX_BYTES)
                                output.write(buf,0,n)
                            }
                            RecoveryData.decode(output.toString("UTF-8"))
                        }?:error("Cannot verify backup")
                        check(verified.digest==pending.digest){"Export verification failed"}
                    }
                    exportedCurrent=pending.digest
                    message=tr("تم تصدير النسخة والتحقق منها.","Backup exported and verified.")
                }catch(e:CancellationException){throw e}
                catch(e:Exception){error=e.message?:"Export failed"}
                finally{busy=false}
            }
        }
    }
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null&&!busy){
            snapshot=null;busy=true;error="";message=""
            scope.launch{
                try{
                    snapshot=withContext(Dispatchers.IO){
                        val bytes=ByteArrayOutputStream()
                        context.contentResolver.openInputStream(uri)?.use{input->
                            val buf=ByteArray(8192)
                            while(true){
                                val n=input.read(buf);if(n<0)break
                                check(bytes.size()+n<=RecoveryData.MAX_BYTES){"Backup exceeds 8 MiB"}
                                bytes.write(buf,0,n)
                            }
                        }?:error("Cannot read backup")
                        val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
                        RecoveryData.decode(text)
                    }
                    message=tr("تم التحقق من بنية الملف وبصمته؛ لم تُستعد أي بيانات.","Schema and checksum verified; nothing restored.")
                }catch(e:CancellationException){throw e}
                catch(e:Exception){error=e.message?:"Import failed"}
                finally{busy=false}
            }
        }
    }
    fun name(key:String)=when(key){
        "settings"->tr("اللغة والمظهر","Language and theme")
        "tasks"->tr("المهام","Tasks")
        "sessions"->tr("المحادثات","Chats")
        else->tr("المكتبة","Library")
    }
    NexusGlassCard(Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            ModuleHeading("recovery","Nexus Recovery",tr("نسخ واستعادة محلية","Local backup and restore"),Icons.Outlined.Restore)
            Text(tr("نسخ البيانات المحلية: المحادثات والمهام والمكتبة واللغة والمظهر.","Local data: chats, tasks, library, language and theme."))
            Text(tr("ملف JSON غير مشفّر. قد تحتوي النصوص والكود على أسرار أدخلتها بنفسك. احفظه في مكان خاص؛ لا ترفعه لخدمة عامة.",
                "Unencrypted JSON. Chats or code may contain secrets you entered. Store privately; do not upload publicly."),color=MaterialTheme.colorScheme.error)
            Text(tr("لا يشمل رموز الربط أو حساب Codex أو بيانات Termux أو سجل الوظائف أو الردود غير المكتملة. البصمة لكشف التلف وليست توقيعاً أمنياً.",
                "Excludes pairing tokens, Codex account, Termux, job ledger and unfinished replies. Checksum detects corruption; it is not a signature."),style=MaterialTheme.typography.bodySmall)
            Button(onClick={exportConfirm=true},enabled=idle&&!busy,modifier=Modifier.fillMaxWidth()){Text(tr("تصدير نسخة احتياطية","Export backup"))}
            OutlinedButton(onClick={importer.launch(arrayOf("application/json","text/plain","application/octet-stream"))},enabled=idle&&!busy,modifier=Modifier.fillMaxWidth()){Text(tr("فحص نسخة احتياطية","Inspect backup"))}
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(message.isNotBlank())Text(message)
            if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
        }
    }
    BridgeRecoveryPanel(state,arabic)
    snapshot?.let{s->
        NexusGlassCard(Modifier.fillMaxWidth()){
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(tr("معاينة النسخة","Backup preview"),style=MaterialTheme.typography.titleLarge)
                Text(tr("المحادثات: ","Chats: ")+s.chats)
                Text(tr("عناصر المكتبة: ","Library items: ")+s.library)
                Text(tr("المهام: ","Tasks: ")+s.tasks)
                TechnicalText("SHA256: "+s.digest)
                Text(tr("صدّر نسخة من بياناتك الحالية قبل الاستعادة. كل زر يستبدل القسم المحدد فقط؛ لا يتم تشغيل أي سكربت.",
                    "Export current data before restoring. Each button replaces only its section; no scripts execute."))
                if(state.unresolvedTurn)Text(tr("عالج الطلب غير المحسوم في المحادثات قبل استعادة سجلها.","Resolve the interrupted chat before restoring chat history."),style=MaterialTheme.typography.bodySmall)
                for(key in listOf("settings","tasks","sessions","library")){
                    OutlinedButton(onClick={confirm=key},enabled=idle&&!busy&&exportedCurrent!=null&&(key!="sessions"||!state.unresolvedTurn),modifier=Modifier.fillMaxWidth()){
                        Text(tr("استعادة ","Restore ")+name(key))
                    }
                }
            }
        }
    }
    if(exportConfirm)AlertDialog(onDismissRequest={exportConfirm=false},title={Text(tr("تصدير ملف غير مشفر؟","Export unencrypted file?"))},
        text={Text(tr("يتضمن النصوص والمكتبة المحلية. اختر مكاناً خاصاً.","Includes local text and library. Choose private storage."))},
        confirmButton={TextButton(onClick={
            exportConfirm=false
            try{
                check(!state.busy&&!state.agentBusy)
                exportPending=RecoveryData.capture(context)
                exporter.launch("Nexus-backup-"+System.currentTimeMillis()+".json")
            }catch(e:Exception){error=e.message?:"Export failed"}
        }){Text(tr("تصدير","Export"))}},
        dismissButton={TextButton(onClick={exportConfirm=false}){Text(tr("إلغاء","Cancel"))}})
    confirm?.let{key->
        AlertDialog(onDismissRequest={confirm=null},title={Text(tr("استبدال القسم؟","Replace section?"))},
            text={Text(name(key)+". "+tr("سيتم استبدال بيانات هذا القسم الحالية بعد التأكد من وجود نسخة مصدّرة مطابقة.","Current section data will be replaced after verifying that a matching backup was exported."))},
            confirmButton={TextButton(onClick={
                confirm=null
                try{
                    check(!state.busy&&!state.agentBusy)
                    check(RecoveryData.capture(context).digest==exportedCurrent){"Current data changed; export again"}
                    val s=snapshot?:error("No validated backup")
                    RecoveryData.restore(context,s,key)
                    exportedCurrent=null
                    onRestored()
                    message=tr("تمت استعادة القسم. صدّر الحالة الحالية قبل استعادة قسم آخر.","Section restored. Export current state before restoring another section.")
                    error=""
                }catch(e:Exception){error=e.message?:"Restore failed"}
            }){Text(tr("استعادة","Restore"))}},
            dismissButton={TextButton(onClick={confirm=null}){Text(tr("إلغاء","Cancel"))}})
    }
}
