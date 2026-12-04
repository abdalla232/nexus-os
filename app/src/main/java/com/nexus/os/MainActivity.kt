package com.nexus.os

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Nexus() }
    }
}
private data class Tile(val id: String, val ar: String, val en: String, val icon: ImageVector)
private val tiles = listOf(
    Tile("ai","الوكيل","Codex",Icons.Outlined.SmartToy),
    Tile("terminal","الطرفية","Terminal",Icons.Outlined.Terminal),
    Tile("files","الملفات","Files",Icons.Outlined.Folder),
    Tile("apps","التطبيقات","Apps",Icons.Outlined.Apps),
    Tile("settings","الإعدادات","Settings",Icons.Outlined.Settings),
    Tile("updates","التحديثات","Updates",Icons.Outlined.Sync),
    Tile("skills","المهارات","Skills",Icons.Outlined.Extension),
    Tile("projects","المشاريع","Projects",Icons.Outlined.Code),
    Tile("trading","التداول","Trading",Icons.Outlined.ShowChart),
    Tile("system","المراقبة","Monitor",Icons.Outlined.Memory),
    Tile("network","الشبكة","Network",Icons.Outlined.Wifi),
    Tile("tools","الأدوات","Tools",Icons.Outlined.Build),
    Tile("guardian","الحماية","Guardian",Icons.Outlined.Shield)
)
private data class Task(val title:String,val done:Boolean)
private fun loadTasks(ctx:Context): List<Task> = runCatching {
    val a=JSONArray(ctx.getSharedPreferences("nexus",0).getString("tasks","[]") ?: "[]")
    List(a.length()) { i -> val t=a.getJSONObject(i); Task(t.getString("title"),t.getBoolean("done")) }
}.getOrDefault(emptyList())
private fun saveTasks(ctx:Context,tasks:List<Task>) {
    val a=JSONArray()
    tasks.forEach { a.put(org.json.JSONObject().put("title",it.title).put("done",it.done)) }
    ctx.getSharedPreferences("nexus",0).edit().putString("tasks",a.toString()).apply()
}
@Composable private fun Glass(modifier:Modifier=Modifier, content:@Composable ColumnScope.()->Unit) {
    val shape=RoundedCornerShape(24.dp)
    Column(modifier.clip(shape)
        .background(MaterialTheme.colorScheme.surface.copy(alpha=.74f))
        .border(1.dp,MaterialTheme.colorScheme.onSurface.copy(alpha=.15f),shape)
        .padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
}
@Composable private fun Nexus() {
    val ctx=LocalContext.current
    val prefs=remember { ctx.getSharedPreferences("nexus",0) }
    var arabic by remember { mutableStateOf(prefs.getBoolean("arabic",true)) }
    var dark by remember { mutableStateOf(prefs.getBoolean("dark",false)) }
    var screen by remember { mutableStateOf("home") }
    val bridge = remember { NexusChatState(ctx.applicationContext) }
    val chatScope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf(loadTasks(ctx)) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var battery by remember { mutableStateOf<Int?>(null) }
    var taskInput by remember { mutableStateOf("") }
    fun tr(ar:String,en:String)=if(arabic) ar else en
    fun changeTasks(next:List<Task>) { tasks=next; saveTasks(ctx,next) }
    LaunchedEffect(screen) {
        if (screen != "home" && screen != "system") return@LaunchedEffect
        while(true) {
            now=System.currentTimeMillis()
            val intent=ctx.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level=intent?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1) ?: -1
            val scale=intent?.getIntExtra(BatteryManager.EXTRA_SCALE,-1) ?: -1
            battery=if(level>=0 && scale>0) level*100/scale else null
            delay(15000)
        }
    }
    BackHandler(screen!="home") { screen="home" }
    val colors=if(dark) darkColorScheme(primary=Color(0xffc9b8ff),surface=Color(0xff242039),onSurface=Color(0xfff5efff))
    else lightColorScheme(primary=Color(0xff57428c),surface=Color(0xfff2edff),onSurface=Color(0xff25203a))
    MaterialTheme(colorScheme=colors) {
        CompositionLocalProvider(LocalLayoutDirection provides if(arabic) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            val background=if(dark) listOf(Color(0xff17182b),Color(0xff302348))
            else listOf(Color(0xffc6cbe8),Color(0xffe2d7f6),Color(0xffb2bce0))
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(background)).safeDrawingPadding().imePadding().padding(horizontal=16.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(screen!="home") TextButton(onClick={screen="home"}) { Text(tr("رجوع","Back")) }
                    else Text("N",fontSize=32.sp,fontWeight=FontWeight.Bold,color=colors.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if(screen=="home") "Nexus OS" else if(screen=="tasks") tr("المهام","Tasks") else if(screen=="scripts") tr("السكربتات","Scripts") else if(screen=="jobs") tr("سجل التنفيذ","Jobs") else if(screen=="library") tr("مكتبتي","Library") else tiles.firstOrNull{it.id==screen}?.let{tr(it.ar,it.en)} ?: "Nexus OS",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                        Text(tr("نسخة تجريبية محلية","Local native preview"),style=MaterialTheme.typography.labelMedium)
                    }
                    IconButton(onClick={screen="settings"}) { Icon(Icons.Outlined.Settings,tr("الإعدادات","Settings")) }
                }
                if (screen == "ai") {
                    NexusChat(bridge, arabic, chatScope, Modifier.weight(1f).fillMaxWidth())
                } else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    when(screen) {
                        "home" -> {
                            Glass(Modifier.fillMaxWidth()) {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(SimpleDateFormat("HH:mm",Locale.getDefault()).format(Date(now)),fontSize=38.sp,fontWeight=FontWeight.Bold)
                                        Text(SimpleDateFormat("EEE, d MMM",if(arabic) Locale.forLanguageTag("ar") else Locale.ENGLISH).format(Date(now)))
                                    }
                                    Column(horizontalAlignment=Alignment.End) {
                                        Text(tr("البطارية","Battery"))
                                        Text(battery?.let{"${it}%"} ?: "—",fontSize=24.sp)
                                    }
                                }
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                Glass(Modifier.weight(1f)) {
                                    Icon(Icons.Outlined.SmartToy,null,tint=colors.primary)
                                    Text("Codex",fontWeight=FontWeight.Bold)
                                    Text(if(bridge.connected) tr("متصل تجريبياً","Lab connected") else tr("غير متصل بعد","Not connected"),style=MaterialTheme.typography.bodySmall)
                                    TextButton(onClick={screen="ai"}) { Text(tr("فتح الوكيل","Open agent")) }
                                }
                                Glass(Modifier.weight(1f)) {
                                    Icon(Icons.Outlined.Checklist,null,tint=colors.primary)
                                    Text(tr("مهامي","My tasks"),fontWeight=FontWeight.Bold)
                                    Text("${tasks.count{it.done}} / ${tasks.size}",style=MaterialTheme.typography.bodyMedium)
                                    TextButton(onClick={screen="tasks"}) { Text(tr("فتح المهام","Open tasks")) }
                                }
                            }
                            tiles.chunked(4).forEach { line ->
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    line.forEach { tile ->
                                        Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable{screen=tile.id}.padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                            Box(Modifier.size(56.dp).clip(RoundedCornerShape(19.dp)).background(colors.surface.copy(alpha=.82f)).border(1.dp,colors.primary.copy(alpha=.18f),RoundedCornerShape(19.dp)),contentAlignment=Alignment.Center) {
                                                Icon(tile.icon,null,Modifier.size(28.dp),tint=colors.primary)
                                            }
                                            Spacer(Modifier.height(5.dp))
                                            Text(tr(tile.ar,tile.en),fontSize=12.sp,textAlign=TextAlign.Center)
                                        }
                                    }
                                    repeat(4-line.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                            Glass(Modifier.fillMaxWidth()) {
                                Text("Nexus Forge",fontWeight=FontWeight.Bold)
                                Text(tr("محرك التطوير المستقل — غير مفعّل","Independent development engine — not active"))
                                TextButton(onClick={screen="updates"}) { Text(tr("حالة التحديثات","Release status")) }
                            }
                        }
                        "settings" -> Glass(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(tr("اللغة العربية","Arabic language"),Modifier.weight(1f))
                                Switch(arabic,{arabic=it;prefs.edit().putBoolean("arabic",it).apply()})
                            }
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(tr("الوضع الداكن","Dark theme"),Modifier.weight(1f))
                                Switch(dark,{dark=it;prefs.edit().putBoolean("dark",it).apply()})
                            }
                            Text("com.nexus.os.preview")
                        }
                        "tasks" -> Glass(Modifier.fillMaxWidth()) {
                            OutlinedTextField(taskInput,{taskInput=it},label={Text(tr("مهمة جديدة","New task"))},modifier=Modifier.fillMaxWidth(),singleLine=true)
                            Button(onClick={changeTasks(tasks+Task(taskInput.trim(),false));taskInput=""},enabled=taskInput.isNotBlank()) { Text(tr("إضافة","Add")) }
                            tasks.forEachIndexed { i,task ->
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Checkbox(task.done,{checked->changeTasks(tasks.mapIndexed{j,t->if(i==j)t.copy(done=checked)else t})})
                                    Text(task.title,Modifier.weight(1f))
                                    TextButton(onClick={changeTasks(tasks.filterIndexed{j,_->j!=i})}) { Text(tr("حذف","Delete")) }
                                }
                            }
                        }
                        "apps" -> NexusApps(arabic) { screen=it }
                        "library" -> NexusLibrary(arabic)
                        "skills", "scripts", "jobs" -> NexusManager(bridge, arabic, screen) { screen=it }
                        "guardian" -> GuardianPanel(bridge, arabic) { screen=it }
                        "tools" -> ToolProviderPanel(bridge, arabic)
                        "terminal" -> RuntimePanel(arabic)
                        "system" -> Glass(Modifier.fillMaxWidth()) {
                            val am=ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                            val mem=ActivityManager.MemoryInfo().also{am.getMemoryInfo(it)}
                            val fs=StatFs(ctx.filesDir.absolutePath)
                            fun gb(bytes:Long)=String.format(Locale.US,"%.1f GB",bytes/1073741824.0)
                            Text("Android ${Build.VERSION.RELEASE}")
                            Text(tr("الذاكرة المتاحة","Available RAM")+": "+gb(mem.availMem))
                            Text(tr("مساحة التخزين المتاحة","Available storage")+": "+gb(fs.availableBytes))
                            Text(tr("معمارية الجهاز","Device ABI")+": "+Build.SUPPORTED_ABIS.joinToString())
                            Text(tr("البطارية","Battery")+": "+(battery?.let{"${it}%"} ?: "—"))
                        }
                        "files" -> Glass(Modifier.fillMaxWidth()) {
                            Text(tr("ملفات التطبيق الخاصة فقط","App-private files only"))
                            val files=ctx.filesDir.listFiles()?.sortedBy{it.name}.orEmpty()
                            if(files.isEmpty()) Text(tr("لا توجد ملفات بعد","No files yet"))
                            files.forEach { Text(it.name) }
                        }
                        "updates" -> Glass(Modifier.fillMaxWidth()) {
                            Text("0.10.0-guardian-lab")
                            Text(tr("لا يوجد محرك تحديث أو استرداد نشط بعد.","No active updater or recovery engine yet."))
                        }
                        else -> Glass(Modifier.fillMaxWidth()) {
                            Text(tr("هذه الوحدة قيد التطوير","Module planned"))
                            Text(tr("لم يتم ربط محرك التشغيل المستقل بعد.","The independent runtime has not been connected yet."))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                if (screen != "ai") Glass(Modifier.fillMaxWidth().padding(vertical=8.dp)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                        listOf("home" to Icons.Outlined.Home,"apps" to Icons.Outlined.Apps,"ai" to Icons.Outlined.SmartToy,"system" to Icons.Outlined.Memory,"settings" to Icons.Outlined.Settings).forEach { (id,icon) ->
                            IconButton(onClick={screen=id}) {
                                Icon(icon,if(id=="home")tr("الرئيسية","Home")else tiles.first{it.id==id}.let{tr(it.ar,it.en)},tint=if(screen==id)colors.primary else colors.onSurface)
                            }
                        }
                    }
                }
            }
        }
    }
}
