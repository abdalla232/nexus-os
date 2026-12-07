package com.nexus.os

import android.app.Activity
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
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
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
internal data class Tile(val id: String, val ar: String, val en: String, val icon: ImageVector)
internal val tiles = listOf(
    Tile("ai","الوكيل","Codex",Icons.Outlined.SmartToy),
    Tile("terminal","الطرفية","Terminal",Icons.Outlined.Terminal),
    Tile("files","الملفات","Files",Icons.Outlined.Folder),
    Tile("trading","ميم كوين","Meme Desk",Icons.Outlined.ShowChart),
    Tile("gmgn","GMGN","GMGN",Icons.Outlined.Analytics),
    Tile("shrine","Shrine Live","Shrine Live",Icons.Outlined.ShowChart),
    Tile("paper","التداول الورقي","Paper",Icons.Outlined.AccountBalanceWallet),
    Tile("auto","التداول التلقائي","AutoTrade",Icons.Outlined.SmartToy),
    Tile("apps","التطبيقات","Apps",Icons.Outlined.Apps),
    Tile("settings","الإعدادات","Settings",Icons.Outlined.Settings),
    Tile("activity","النشاط","Activity",Icons.Outlined.Notifications),
    Tile("tasks","المهام","Tasks",Icons.Outlined.Checklist),
    Tile("updates","التحديثات","Updates",Icons.Outlined.Sync),
    Tile("skills","المهارات","Skills",Icons.Outlined.Extension),
    Tile("system","المراقبة","Monitor",Icons.Outlined.Memory),
    Tile("tools","الأدوات","Tools",Icons.Outlined.Build),
    Tile("guardian","الحماية","Guardian",Icons.Outlined.Shield),
    Tile("forge","التطوير","Forge",Icons.Outlined.Build),
    Tile("recovery","الاستعادة","Recovery",Icons.Outlined.Restore)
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
    NexusGlassCard(modifier) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
@Composable private fun Nexus() {
    val ctx=LocalContext.current
    val prefs=remember { ctx.getSharedPreferences("nexus",0) }
    var arabic by remember { mutableStateOf(prefs.getBoolean("arabic",true)) }
    // One-time V30 visual migration; subsequent user theme changes are preserved.
    var dark by remember { mutableStateOf(if(prefs.getBoolean("pro_theme_initialized",false)) prefs.getBoolean("dark",true) else true) }
    LaunchedEffect(Unit) {
        if(!prefs.getBoolean("pro_theme_initialized",false)) prefs.edit().putBoolean("dark",true).putBoolean("pro_theme_initialized",true).apply()
    }
    var navigation by rememberSaveable { mutableStateOf(arrayListOf("home")) }
    val screen = navigation.last()
    val screenState = rememberSaveableStateHolder()
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    fun navigate(target:String){ navigation=NexusNavigation.push(navigation,target,"home") }
    fun goBack(){ navigation=NexusNavigation.back(navigation,"home") }
    var accent by remember { mutableIntStateOf(prefs.getInt("experience_accent",0).coerceIn(0,3)) }
    var compact by remember { mutableStateOf(prefs.getBoolean("experience_compact",true)) }
    var showClock by remember { mutableStateOf(prefs.getBoolean("experience_clock",true)) }
    var showWidgets by remember { mutableStateOf(prefs.getBoolean("experience_widgets",true)) }
    var homeSearch by rememberSaveable { mutableStateOf("") }
    var dexMint by rememberSaveable { mutableStateOf("") }
    var paperMint by rememberSaveable { mutableStateOf("") }
    var autoMint by rememberSaveable { mutableStateOf("") }
    var shrineMint by rememberSaveable { mutableStateOf("") }
    var pinned by remember { mutableStateOf(prefs.getStringSet("experience_pins",setOf("ai","files","trading","terminal","apps")).orEmpty().toSet()) }
    var customizePins by remember { mutableStateOf(false) }
    var showModules by rememberSaveable { mutableStateOf(true) }
    var taskFilter by rememberSaveable { mutableIntStateOf(0) }
    var taskSearch by rememberSaveable { mutableStateOf("") }
    var taskEdit by remember { mutableStateOf<Int?>(null) }
    var taskEditText by remember { mutableStateOf("") }
    var taskDelete by remember { mutableStateOf<Int?>(null) }
    val bridge = remember { NexusSession.state(ctx.applicationContext) }
    val chatScope = NexusSession.scope
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember(lifecycle){mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    DisposableEffect(lifecycle){
        val observer=LifecycleEventObserver{_,_->resumed=lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)}
        lifecycle.addObserver(observer)
        onDispose{lifecycle.removeObserver(observer)}
    }
    LaunchedEffect(resumed,bridge.keepAlive,bridge.wantsConnection){
        if(!bridge.keepAlive||!bridge.wantsConnection) NexusConnectionService.stop(ctx)
        else if(resumed){
            try{NexusConnectionService.start(ctx)}
            catch(_:Exception){bridge.error=if(arabic)"تعذر تشغيل خدمة الخلفية؛ سيعاد الاتصال عند فتح التطبيق" else "Background service unavailable; reconnect on resume"}
        }
    }
    LaunchedEffect(resumed,bridge.wantsConnection){
        if(resumed&&bridge.wantsConnection){
            while(true){bridge.refreshConnection();delay(15000)}
        }
    }
    var tasks by remember { mutableStateOf(loadTasks(ctx)) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var battery by remember { mutableStateOf<Int?>(null) }
    var taskInput by rememberSaveable { mutableStateOf("") }
    fun tr(ar:String,en:String)=if(arabic) ar else en
    fun changeTasks(next:List<Task>) { tasks=next; saveTasks(ctx,next) }
    LaunchedEffect(screen, resumed, showClock) {
        if (!resumed || (screen != "system" && (screen != "home" || !showClock))) return@LaunchedEffect
        while(true) {
            now=System.currentTimeMillis()
            val intent=ctx.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level=intent?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1) ?: -1
            val scale=intent?.getIntExtra(BatteryManager.EXTRA_SCALE,-1) ?: -1
            battery=if(level>=0 && scale>0) level*100/scale else null
            delay(if (screen == "home") 60_000L - now % 60_000L else 15_000L)
        }
    }
    BackHandler(navigation.size>1) { goBack() }
    val colors = remember(dark, accent) { nexusColors(dark, accent) }
    val backdrop = remember(colors) {
        Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(colors.background, colors.primary, .09f), colors.background))
    }
    SideEffect {
        (ctx as? Activity)?.window?.let { window ->
            val insets = WindowCompat.getInsetsController(window, window.decorView)
            insets.isAppearanceLightStatusBars = !dark
            insets.isAppearanceLightNavigationBars = !dark
        }
    }
    MaterialTheme(colorScheme=colors,shapes=NexusShapes,typography=NexusTypography) {
        CompositionLocalProvider(LocalLayoutDirection provides if(arabic) LayoutDirection.Rtl else LayoutDirection.Ltr, LocalContentColor provides colors.onBackground) {
            Column(Modifier.fillMaxSize().background(backdrop).safeDrawingPadding().imePadding().padding(horizontal=if(screen=="ai"&&bridge.compactChat)8.dp else if(compact)12.dp else 16.dp)) {
                if(screen!="ai") Row(Modifier.fillMaxWidth().padding(vertical=if(compact)6.dp else 12.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(screen!="home") NexusHeaderAction(Icons.AutoMirrored.Outlined.ArrowBack,tr("رجوع","Back")){backDispatcher?.onBackPressed() ?: goBack()}
                    else Icon(painterResource(R.drawable.ic_nexus), null, Modifier.size(44.dp), tint = colors.primary)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if(screen=="home") "Nexus OS" else if(screen=="tasks") tr("المهام","Tasks") else if(screen=="scripts") tr("السكربتات","Scripts") else if(screen=="jobs") tr("سجل التنفيذ","Jobs") else if(screen=="library") tr("مكتبتي","Library") else tiles.firstOrNull{it.id==screen}?.let{tr(it.ar,it.en)} ?: "Nexus OS",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold,color=colors.onBackground,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    NexusHeaderAction(Icons.Outlined.Settings,tr("الإعدادات","Settings")){navigate("settings")}
                }
                if (screen == "ai") {
                    NexusChat(bridge, arabic, chatScope, Modifier.weight(1f).fillMaxWidth(),
                        onHome={navigate("home")}, onSettings={navigate("settings")}, openModule={navigate(it)})
                } else screenState.SaveableStateProvider(screen) { Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(if(compact)8.dp else 12.dp)) {
                    when(screen) {
                        "home" -> {
                            NexusGlassCard(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(colors.surface,colors.primaryContainer))).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Text(tr("مركز السوق والأبحاث","Market & research"), Modifier.weight(1f),
                                            style = MaterialTheme.typography.headlineMedium, color = colors.onSurface)
                                        ModuleIcon("trading", Icons.Outlined.ShowChart, Modifier.size(48.dp))
                                    }
                                    Text(tr("Solana · Pump.fun · PumpSwap · محاكاة فقط","Solana · Pump.fun · PumpSwap · Paper only"),style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant)
                                    NexusConnection(bridge.connected, arabic)
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                        NexusAction(tr("التداول","AutoTrade"),Icons.Outlined.ShowChart,{navigate("auto")},Modifier.weight(1f))
                                        NexusAction("GMGN",Icons.Outlined.Analytics,{navigate("gmgn")},Modifier.weight(1f),primary=false)
                                    }
                                    TextButton(onClick={navigate("paper")}){Text(tr("المحفظة الورقية اليدوية","Manual paper wallet"))}
                                }
                            }
                            if(showClock)Surface(Modifier.fillMaxWidth(),shape=MaterialTheme.shapes.large,color=colors.surface,border=androidx.compose.foundation.BorderStroke(1.dp,colors.outlineVariant)){
                                Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                    Text(tr("مساحة Nexus","Nexus workspace"),style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant)
                                    Row(verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f)){
                                            Text(SimpleDateFormat("HH:mm",Locale.getDefault()).format(Date(now)),fontSize=23.sp,fontWeight=FontWeight.Bold,color=colors.onSurface)
                                            Text(SimpleDateFormat("EEE, d MMM",if(arabic) Locale.forLanguageTag("ar") else Locale.ENGLISH).format(Date(now)),style=MaterialTheme.typography.bodyMedium,color=colors.onPrimaryContainer)
                                        }
                                        Column(horizontalAlignment=Alignment.End){
                                            Icon(Icons.Outlined.BatteryStd,null,tint=colors.onPrimaryContainer)
                                            Text(battery?.let{"${it}%"}?:"—",style=MaterialTheme.typography.titleLarge,color=colors.onPrimaryContainer)
                                        }
                                    }
                                    battery?.let{LinearProgressIndicator(progress={it.coerceIn(0,100)/100f},modifier=Modifier.fillMaxWidth().height(3.dp))}
                                }
                            }
                            if(showWidgets){
                                NexusSection(tr("نظرة سريعة","At a glance"))
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    Glass(Modifier.weight(1f).clickable{navigate("ai")}){
                                        ModuleIcon("ai",Icons.Outlined.SmartToy,Modifier.size(40.dp))
                                        Text("Codex",style=MaterialTheme.typography.titleMedium)
                                        Text(if(bridge.connected)tr("متصل","Connected")else tr("غير متصل","Offline"),style=MaterialTheme.typography.labelMedium,color=colors.onSurfaceVariant)
                                        Text(if(bridge.busy)tr("يعمل الآن","Working")else tr("فتح المحادثة","Open chat"),style=MaterialTheme.typography.labelSmall)
                                    }
                                    Glass(Modifier.weight(1f).clickable{navigate("tasks")}){
                                        ModuleIcon("tasks",Icons.Outlined.Checklist,Modifier.size(40.dp))
                                        Text(tr("مهامي","My tasks"),style=MaterialTheme.typography.titleMedium)
                                        Text("${tasks.count{it.done}} / ${tasks.size}",style=MaterialTheme.typography.titleSmall)
                                        LinearProgressIndicator(progress={if(tasks.isEmpty())0f else tasks.count{it.done}.toFloat()/tasks.size},modifier=Modifier.fillMaxWidth())
                                    }
                                }
                                ModuleRow("shrine","Shrine Live",tr("رصد الصفقات والشموع","Observed trades and candlesticks"),Icons.Outlined.ShowChart){navigate("shrine")}
                            }
                            val shortcuts = remember(pinned) { tiles.filter { it.id in pinned } }
                            if (shortcuts.isNotEmpty()) {
                                NexusSection(tr("الاختصارات المثبتة", "Pinned shortcuts"))
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    shortcuts.forEach { tile ->
                                        AssistChip(onClick = { navigate(tile.id) }, label = { Text(tr(tile.ar, tile.en)) },
                                            leadingIcon = { Icon(tile.icon, null, Modifier.size(18.dp)) },
                                            modifier = Modifier.heightIn(min = 48.dp))
                                    }
                                }
                            }
                            OutlinedTextField(homeSearch,{homeSearch=it.take(80)},singleLine=true,label={Text(tr("ابحث عن وحدة","Find a module"))},leadingIcon={Icon(Icons.Outlined.Search,null)},modifier=Modifier.fillMaxWidth())
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                TextButton(onClick = { showModules = !showModules }, modifier = Modifier.weight(1f), enabled = homeSearch.isBlank()) {
                                    Text(tr("التطبيقات", "Modules"))
                                    Icon(if (showModules || homeSearch.isNotBlank()) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                                }
                                TextButton(onClick={customizePins=true}){Text(tr("تثبيت اختصارات","Pin shortcuts"))}
                            }
                            if(customizePins)AlertDialog(onDismissRequest={customizePins=false},title={Text(tr("اختصارات الرئيسية","Home shortcuts"))},text={Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState())){
                                tiles.forEach{tile->Row(verticalAlignment=Alignment.CenterVertically){Checkbox(tile.id in pinned,{checked->pinned=if(checked)pinned+tile.id else pinned-tile.id;prefs.edit().putStringSet("experience_pins",pinned.toSet()).apply()});Text(tr(tile.ar,tile.en))}}
                            }},confirmButton={TextButton(onClick={customizePins=false}){Text(tr("تم","Done"))}})
                            val modules = remember(homeSearch, pinned) {
                                tiles.filter { it.ar.contains(homeSearch, true) || it.en.contains(homeSearch, true) }
                                    .sortedBy { it.id !in pinned }
                            }
                            Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (showModules || homeSearch.isNotBlank()) {
                                    if (modules.isEmpty()) NexusStatus(tr("لا توجد وحدات مطابقة", "No matching modules"))
                                    modules.chunked(2).forEach { line ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            line.forEach { tile ->
                                                val width = if (line.size == 1) Modifier.fillMaxWidth() else Modifier.weight(1f)
                                                AssistChip(onClick = { navigate(tile.id) }, label = { Text(tr(tile.ar, tile.en), maxLines = 2) },
                                                    leadingIcon = { Icon(tile.icon, null, Modifier.size(20.dp)) },
                                                    modifier = width.heightIn(min = 48.dp))
                                            }
                                        }
                                    }
                                }
                            }

                        }
                        "settings" -> {
                            NexusSection(tr("اللغة والمظهر","Language and appearance"))
                            Glass(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(tr("اللغة العربية","Arabic language"),Modifier.weight(1f))
                                Switch(arabic,{arabic=it;prefs.edit().putBoolean("arabic",it).apply()})
                            }
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text(tr("الوضع الداكن","Dark theme"),Modifier.weight(1f))
                                Switch(dark,{dark=it;prefs.edit().putBoolean("dark",it).apply()})
                            }
                            }
                            Glass(Modifier.fillMaxWidth()) {
                            ExperienceSettings(arabic,accent,compact,showClock,showWidgets,
                                {accent=it;prefs.edit().putInt("experience_accent",it).apply()},
                                {compact=it;prefs.edit().putBoolean("experience_compact",it).apply()},
                                {showClock=it;prefs.edit().putBoolean("experience_clock",it).apply()},
                                {showWidgets=it;prefs.edit().putBoolean("experience_widgets",it).apply()})
                            }
                            NexusSection(tr("النظام","System"))
                            ModuleRow("activity",tr("النشاط والإشعارات","Activity and notifications"),tr("حالة المحركات والمهام","Engine and task status"),Icons.Outlined.Notifications){navigate("activity")}
                            ModuleRow("skills",tr("المهارات والتطبيقات","Skills and apps"),tr("فهرس المهارات وأدوات العمل","Project skills and work tools"),Icons.Outlined.Extension){navigate("skills")}
                            ModuleRow("system",tr("موارد الجهاز","Device resources"),tr("الذاكرة والمراقبة","Memory and monitoring"),Icons.Outlined.Memory){navigate("system")}
                            ModuleRow("recovery",tr("النسخ والاستعادة","Backup and recovery"),tr("البيانات المدعومة","Supported data"),Icons.Outlined.Restore){navigate("recovery")}
                            ModuleRow("updates",tr("حول الإصدار","About this release"),"Build 55 · com.nexus.os.preview",Icons.Outlined.Info){navigate("updates")}
                        }
                        "tasks" -> {
                            Glass(Modifier.fillMaxWidth()) {
                                ModuleHeading("tasks",tr("مهامي","My tasks"),tr("تنظيم العمل اليومي","Organize your work"),Icons.Outlined.Checklist)
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(tr("مكتملة","Done")+" · "+tasks.count{it.done},style=MaterialTheme.typography.titleMedium);Text(tr("متبقية","Open")+" · "+tasks.count{!it.done},style=MaterialTheme.typography.titleMedium)}
                                LinearProgressIndicator(progress={if(tasks.isEmpty())0f else tasks.count{it.done}.toFloat()/tasks.size},modifier=Modifier.fillMaxWidth())
                                OutlinedTextField(taskInput,{taskInput=it.take(500)},label={Text(tr("مهمة جديدة","New task"))},modifier=Modifier.fillMaxWidth(),singleLine=true)
                                Button(onClick={changeTasks(tasks+Task(taskInput.trim(),false));taskInput=""},enabled=taskInput.isNotBlank()&&tasks.size<1000,modifier=Modifier.fillMaxWidth()) { Text(tr("إضافة","Add")) }
                                OutlinedTextField(taskSearch,{taskSearch=it.take(100)},label={Text(tr("بحث بالمهام","Search tasks"))},modifier=Modifier.fillMaxWidth(),singleLine=true)
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                    listOf(tr("الكل","All"),tr("متبقية","Open"),tr("مكتملة","Done")).forEachIndexed{i,label->FilterChip(selected=taskFilter==i,onClick={taskFilter=i},label={Text(label)})}
                                }
                            }
                            tasks.forEachIndexed { i,task ->
                                if(task.title.contains(taskSearch,true)&&(taskFilter==0||taskFilter==1&&!task.done||taskFilter==2&&task.done)){
                                    Card(Modifier.fillMaxWidth()){Row(Modifier.padding(4.dp).heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                                        Checkbox(task.done,{checked->changeTasks(tasks.mapIndexed{j,t->if(i==j)t.copy(done=checked)else t})})
                                        ConversationText(task.title,Modifier.weight(1f),MaterialTheme.typography.bodyMedium)
                                        IconButton(onClick={taskEdit=i;taskEditText=task.title}){Icon(Icons.Outlined.Edit,tr("تحرير","Edit"))}
                                        IconButton(onClick={taskDelete=i}){Icon(Icons.Outlined.Delete,tr("حذف","Delete"))}
                                    }}
                                }
                            }
                            taskEdit?.let{i->AlertDialog(onDismissRequest={taskEdit=null},title={Text(tr("تعديل المهمة","Edit task"))},text={OutlinedTextField(taskEditText,{taskEditText=it.take(500)})},
                                confirmButton={TextButton(enabled=taskEditText.isNotBlank(),onClick={changeTasks(tasks.mapIndexed{j,t->if(j==i)t.copy(title=taskEditText.trim())else t});taskEdit=null}){Text(tr("حفظ","Save"))}},
                                dismissButton={TextButton(onClick={taskEdit=null}){Text(tr("إلغاء","Cancel"))}})}
                            taskDelete?.let{i->AlertDialog(onDismissRequest={taskDelete=null},title={Text(tr("حذف المهمة؟","Delete task?"))},text={Text(tasks.getOrNull(i)?.title.orEmpty())},
                                confirmButton={TextButton(onClick={changeTasks(tasks.filterIndexed{j,_->j!=i});taskDelete=null}){Text(tr("حذف","Delete"))}},
                                dismissButton={TextButton(onClick={taskDelete=null}){Text(tr("إلغاء","Cancel"))}})}
                        }
                        "gmgn" -> GmgnPanel(bridge,arabic,{brief->
                            if(!bridge.busy&&!bridge.agentBusy&&bridge.prompt.isBlank()){bridge.prompt=brief;navigate("ai");true}else false
                        },{mint->if(dexMint!=mint)screenState.removeState("trading");dexMint=mint;navigate("trading")},{mint->if(paperMint!=mint)screenState.removeState("paper");paperMint=mint;navigate("paper")},{mint->if(autoMint!=mint)screenState.removeState("auto");autoMint=mint;navigate("auto")})
                        "shrine" -> ShrineLivePanel(bridge,arabic,shrineMint,foreground=resumed){brief->
                            if(!bridge.busy&&!bridge.agentBusy&&bridge.prompt.isBlank()){bridge.prompt=brief.take(4000);navigate("ai");true}else false
                        }
                        "auto" -> AutoTradeWorkspace(bridge,arabic,autoMint,{navigate("gmgn")},{mint->
                            if(shrineMint!=mint)screenState.removeState("shrine");shrineMint=mint;navigate("shrine")
                        }){brief->
                            if(!bridge.busy&&!bridge.agentBusy&&bridge.prompt.isBlank()){
                                bridge.prompt=brief.take(4000);navigate("ai");true
                            }else false
                        }
                        "paper" -> PaperPanel(bridge,arabic,paperMint,resumed){navigate("gmgn")}
                        "trading" -> NexusMemeDesk(arabic,dexMint){brief->
                            if(!bridge.busy&&!bridge.agentBusy&&bridge.prompt.isBlank()){
                                bridge.prompt=brief.take(4000);navigate("ai");true
                            }else false
                        }
                        "activity" -> NexusActivityCenter(bridge,arabic,tasks.count{!it.done},tasks.count{it.done}){navigate(it)}
                        "apps" -> NexusApps(arabic) { navigate(it) }
                        "library" -> NexusLibrary(arabic)
                        "skills", "scripts", "jobs" -> NexusManager(bridge, arabic, screen, resumed) { navigate(it) }
                        "recovery" -> RecoveryPanel(bridge, arabic) {
                            arabic=prefs.getBoolean("arabic",true)
                            dark=prefs.getBoolean("dark",true)
                            tasks=loadTasks(ctx)
                            bridge.reloadRecoveredChats()
                        }
                        "forge" -> ForgePanel(bridge, arabic) { navigate(it) }
                        "guardian" -> GuardianPanel(bridge, arabic) { navigate(it) }
                        "tools" -> ToolProviderPanel(bridge, arabic)
                        "terminal" -> RuntimePanel(arabic)
                        "system" -> SupervisorPanel(bridge, arabic, battery) { navigate(it) }
                        "files" -> NexusFiles(arabic){text->
                            if(!bridge.busy&&!bridge.agentBusy&&bridge.prompt.isBlank()){
                                bridge.prompt=(tr("راجع النص التالي دون تنفيذه:\n","Review the following text without executing it:\n")+text).take(4000)
                                navigate("ai");true
                            }else false
                        }
                        "updates" -> Glass(Modifier.fillMaxWidth()) {
                            Text("V0.23.11 · Build 55",style=MaterialTheme.typography.titleLarge)
                            Text(tr("التثبيت يدوي؛ لا تحديث تلقائي. استعمل الاستعادة للنسخ المدعومة.","Manual installation; no automatic updater. Use Recovery for supported backups."))
                            OutlinedButton(onClick={navigate("recovery")}){Text(tr("الاستعادة","Recovery"))}
                        }
                        else -> Glass(Modifier.fillMaxWidth()) {
                            Text(tr("هذه الوحدة قيد التطوير","Module planned"))
                            Text(tr("لم يتم ربط محرك التشغيل المستقل بعد.","The independent runtime has not been connected yet."))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                }
                if(screen!="ai" && WindowInsets.ime.getBottom(LocalDensity.current)==0)NexusDock(screen,arabic){navigate(it)}
            }
        }
    }
}
