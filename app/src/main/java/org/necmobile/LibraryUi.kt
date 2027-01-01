package org.necmobile

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.function.IntConsumer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
internal class LibraryUi(private val activity: MainActivity) {
    private var revision by mutableIntStateOf(0)
    private var launchGame by mutableStateOf<GameLibrary.Game?>(null)
    private var settingsGame by mutableStateOf<GameLibrary.Game?>(null)
    private var defaultsOnly by mutableStateOf(false)
    private var launching by mutableStateOf(false)
    private var launchError by mutableStateOf("")
    private var fontCandidates by mutableStateOf<List<FontResources.Candidate>>(emptyList())
    private var importedFont by mutableStateOf("")
    private var dosDraft by mutableStateOf<DosLibrary.Draft?>(null)
    private var dosTemplates by mutableStateOf<List<DosLibrary.Template>>(emptyList())
    private var dosError by mutableStateOf("")
    private var page by mutableStateOf("library")
    private var managementGame by mutableStateOf<GameLibrary.Game?>(null)
    private data class Choice(val title: String, val items: List<String>, val selected: Int, val action: IntConsumer)
    private var choice by mutableStateOf<Choice?>(null)
    private var errorMessage by mutableStateOf("")
    private var document by mutableStateOf<Pair<String, String>?>(null)
    private var importOpen by mutableStateOf(false)
    private var importPlan by mutableStateOf<GameImport?>(null)
    private var importName by mutableStateOf("")
    private var manualName by mutableStateOf(false)
    private val preferences = activity.getSharedPreferences("library-ui", 0)
    private var desktop by mutableStateOf(preferences.getBoolean("desktop",false))
    private var trackpad by mutableStateOf(preferences.getBoolean("desktop-trackpad",false))
    private var exhibit by mutableStateOf(false)
    private var welcome by mutableStateOf(!preferences.getBoolean("guideSeen",false))
    private var guideStep by mutableIntStateOf(-1)
    private var firstGuide by mutableStateOf(false)
    private var about by mutableStateOf(false)
    var checkingUpdates by mutableStateOf(false)
    private var update by mutableStateOf(ReleaseUpdates.Result(activity))
    fun refreshUpdates() { update = ReleaseUpdates.Result(activity) }
    fun openUpdates() { page = "updates" }
    fun openGuide() { firstGuide=false; page = "settings"; guideStep = 0 }
    private fun finishWelcome() { welcome=false; preferences.edit().putBoolean("guideSeen",true).apply() }
    private var storageUsage by mutableStateOf<AppStorage.Usage?>(null)
    private var storageMessage by mutableStateOf("")
    private var storageProblem=false
    private var storageCompleted by mutableIntStateOf(0)
    private var importRevision by mutableIntStateOf(0)

    fun changed() { revision++ }
    fun observe() { revision }
    fun openManagement(game: GameLibrary.Game) { managementGame = game }
    fun entriesChanged(games: List<GameLibrary.Game>) {
        managementGame?.let { previous -> managementGame = games.firstOrNull { it.id == previous.id } }
        settingsGame?.let { previous -> settingsGame = games.firstOrNull { it.id == previous.id } }
    }
    fun showChoices(title: String, items: Array<String>, selected: Int, action: IntConsumer) { choice = Choice(title, items.toList(), selected, action) }
    fun showError(message: String?) { errorMessage = message ?: "操作未完成" }
    fun showDocument(title: String, text: String) { document = title to text }
    fun openPlatformSettings() { page = "settings" }
    fun openImport() { importPlan=null;manualName=false;importOpen=true }
    fun reviewImport(plan:GameImport,rename:Boolean){importPlan=plan;importName=plan.title;manualName=rename;importOpen=true}
    fun importFinished() { importOpen=false;importPlan=null;page="library";importRevision++ }
    fun showStorage(usage: AppStorage.Usage, message: String?) {
        storageUsage = usage
        if(message!=null){storageMessage=message;storageCompleted++} else if(storageProblem)storageMessage=""
        storageProblem=false
    }
    fun storageError(message:String?) {storageProblem=true;storageUsage=null;storageMessage=message?:"无法读取应用用量"}
    fun openLaunch(game: GameLibrary.Game, defaults: Boolean) {
        launchError = ""; defaultsOnly = defaults; launching = false; launchGame = game
    }
    fun openSettings(game: GameLibrary.Game) {
        settingsGame = game; fontCandidates = emptyList(); importedFont = ""
        if (activity.currentPlatform() == 98) activity.loadFonts(game)
    }
    fun fontsLoaded(id: String, fonts: List<FontResources.Candidate>) { if (settingsGame?.id == id) fontCandidates = fonts }
    fun fontImported(id: String, name: String) {
        settingsGame?.takeIf { it.id == id }?.let { importedFont = name; activity.loadFonts(it) }
    }
    fun closeSettings() { settingsGame = null }
    fun launchSucceeded() { launching = false; launchGame = null }
    fun launchFailed(message: String?) {
        launching = false; launchError = message ?: "启动未完成"
        if (launchGame == null) showError(launchError)
    }
    fun playerReturned() { launching = false; changed() }
    fun openDos(draft: DosLibrary.Draft, templates: List<DosLibrary.Template>) { importOpen=false;dosDraft = draft; dosTemplates = templates; dosError = "" }
    fun dosTemplatesLoaded(templates: List<DosLibrary.Template>) { dosTemplates = templates }
    fun dosFinished() { dosDraft = null; dosError = "" }
    fun dosFailed(error: String?) { dosError = error ?: "DOS 目录导入未完成" }
    fun createView(): View = ComposeView(activity).apply {
        setContent {
            LibraryTheme(desktop && !exhibit) { this@LibraryUi.Content() }
        }
    }
    @Composable private fun Content() {
        val platform = activity.currentPlatform()
        var search88 by rememberSaveable { mutableStateOf("") }
        var search98 by rememberSaveable { mutableStateOf("") }
        var filter88 by rememberSaveable { mutableIntStateOf(0) }
        var filter98 by rememberSaveable { mutableIntStateOf(0) }
        val list88 = rememberLazyListState()
        val list98 = rememberLazyListState()
        val desktopState=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        val panelState=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        LaunchedEffect(importRevision) {
            if (importRevision > 0) {
                if (platform == 88) { search88 = ""; filter88 = 0; list88.scrollToItem(0) }
                else { search98 = ""; filter98 = 0; list98.scrollToItem(0) }
            }
        }
        val snackbar = remember { SnackbarHostState() }
        DisposableEffect(Unit) {
            val prefs = ReleaseUpdates.prefs(activity)
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == "checked" || key == "feed") refreshUpdates()
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        val progress = activity.progressText()
        val busy = activity.isWorking()
        LaunchedEffect(progress, busy) {
            if (!busy && progress.isNotEmpty()) snackbar.showSnackbar(progress)
        }
        BackHandler(enabled = exhibit || busy || settingsGame != null || managementGame != null || launchGame != null || dosDraft != null || importOpen || page != "library") {
            when {
                launching || activity.isWorking() -> Unit
                exhibit -> exhibit=false
                dosDraft != null -> { activity.discardDos(dosDraft!!); dosDraft = null }
                importOpen -> { importOpen = false; activity.cancelImport() }
                launchGame != null -> launchGame = null
                settingsGame != null -> settingsGame = null
                managementGame != null -> managementGame = null
                else -> page = if(desktop) "library" else LibraryPage.from(page).parent ?: "library"
            }
        }
        val settings = settingsGame
        val managed = managementGame
        // Retain the active detail tab while a machine editor covers it.
        // Closing the game releases the draft and its scroll positions.
        val detailState=key(managed?.id){androidx.compose.runtime.saveable.rememberSaveableStateHolder()}
        Box(Modifier.fillMaxSize().background(Color(0xff0c100f)), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.fillMaxHeight().widthIn(max = if(exhibit || desktop) 1400.dp else 600.dp).fillMaxWidth().background(LibraryBackground)) {
                when {
                    exhibit -> MachineExhibit(platform){exhibit=false}
                    desktop -> desktopState.SaveableStateProvider(platform) {
                        val title=when{
                            settings!=null -> "机器设置"
                            managed!=null -> "游戏管理"
                            page=="settings" -> "设置"
                            page=="storage" -> "存储清理"
                            page=="updates" -> "最近更新"
                            else -> null
                        }
                        val panelKey=when{settings!=null->"machine/"+settings.id;managed!=null->"game/"+managed.id;else->page}
                        ComputerDesktop(platform,activity.gameEntries(),{next->
                            if(next!=platform){settingsGame=null;managementGame=null;activity.selectPlatform(next)}
                        },activity::addGame,activity::playOrContinue,activity::hasSession,::openManagement,{exhibit=true},trackpad,{
                            trackpad=!trackpad;preferences.edit().putBoolean("desktop-trackpad",trackpad).apply()
                        },page,panelKey,title,busy,panelState,update.available,closeWindow={
                            when{settingsGame!=null->settingsGame=null;managementGame!=null->managementGame=null;else->page="library"}
                        },navigate={tab->managementGame=null;settingsGame=null;page=tab}){
                            when{
                                settings!=null -> Settings(settings,platform)
                                managed!=null -> Management(managed,platform)
                                page=="settings" -> PlatformSettings(platform,Modifier)
                                page=="storage" -> Storage(Modifier)
                                page=="updates" -> Updates(Modifier)
                            }
                        }
                    }
                    settings != null -> Settings(settings, platform)
                    managed != null -> detailState.SaveableStateProvider("detail"){Management(managed, platform)}
                    else -> Home(platform, if (platform == 88) search88 else search98,
                        { if (platform == 88) search88 = it else search98 = it },
                        if (platform == 88) filter88 else filter98,
                        { if (platform == 88) filter88 = it else filter98 = it },
                        if (platform == 88) list88 else list98,panelState)
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(12.dp).padding(bottom = if (managed == null && settings == null) 76.dp else 12.dp))
            }
        }
        launchGame?.let { LaunchSheet(it, platform) }
        dosDraft?.let { DosWizard(it) }
        if (importOpen) ImportSheet(platform)
        choice?.let { current ->
            Sheet(current.title, { choice = null }) {
                current.items.forEachIndexed { index, item ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = !busy) {
                        choice = null; current.action.accept(index)
                    }.background(if (index == current.selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).padding(12.dp).heightIn(min = 32.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(item, Modifier.weight(1f))
                        if (index == current.selected) LibraryIcon(LibrarySymbol.Check, tint = LibraryAccent)
                    }
                }
            }
        }
        if (errorMessage.isNotEmpty()) AlertDialog(onDismissRequest = { errorMessage = "" }, title = { Text("操作未完成") },
            text = { Text(errorMessage) }, confirmButton = { TextButton(onClick = { errorMessage = "" }) { Text("知道了") } })
        document?.let { (title, text) ->
            Sheet(title, { document = null }) { SelectionContainer { Text(text, style = MaterialTheme.typography.bodySmall) } }
        }
        if(welcome) AlertDialog(onDismissRequest={finishWelcome()},title={Text("第一次使用 NEC Mobile？")},text={Text("用四步了解导入、换盘、操作与保存。以后可在设置中重新查看。")},confirmButton={TextButton(onClick={finishWelcome();firstGuide=true;guideStep=0}){Text("开始引导")}},dismissButton={TextButton(onClick={finishWelcome()}){Text("跳过")}})
        if(about) AlertDialog(onDismissRequest={about=false}, title={Text("关于 NEC Mobile")}, text={
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                Image(androidx.compose.ui.res.painterResource(R.drawable.ic_launcher),null,Modifier.size(56.dp))
                Column { Text("NEC Mobile  "+BuildConfig.VERSION_NAME,style=MaterialTheme.typography.titleMedium); Text("作者  @yy487",color=LibraryMuted) }
            }
        },confirmButton={TextButton(onClick={about=false}){Text("关闭")}})
        if(guideStep>=0) {
            val steps=listOf("选择平台与游戏" to "先切到 PC-98 或 PC-88，再点添加游戏。同款游戏的多张软盘放在一条记录中。文件夹默认使用文件夹名，也可以手动命名。",
                "选择启动盘与换盘" to "软驱 A 通常放启动盘，B 可放第二张。游戏要求换盘时，打开工具球的换盘菜单并选择指定软驱。DOS 游戏目录可在 PC-98 库建立专用硬盘。",
                "操作与资源" to "滑动可输入方向，轻触确认；鼠标模式下滑动移动光标。工具球可打开键盘。游戏管理中可选择字体、声卡和 SF2 音色库。",
                "保存、清理与更新" to "退出或切后台保存自动会话。进度页可浏览游戏存档，游戏内保存写入磁盘。管理页可以补盘、恢复备份或清理存储，版本记录在设置中。")
            Sheet("新手引导 · "+(guideStep+1)+"/"+steps.size,{guideStep=-1}) {
                Text(steps[guideStep].first,style=MaterialTheme.typography.titleMedium);Text(steps[guideStep].second)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick={guideStep--},enabled=guideStep>0){Text("上一步")}
                    Button(onClick={
                        if(guideStep<steps.lastIndex)guideStep++ else {
                            guideStep=-1
                            if(firstGuide){page="library";activity.addGame()}
                        }
                    }){Text(if(guideStep<steps.lastIndex)"下一步" else if(firstGuide)"导入第一款游戏" else "完成")}
                }
            }
        }
    }
    @Composable private fun Header(title: String = "NEC Mobile", back: (() -> Unit)? = null, action: @Composable RowScope.() -> Unit = {}) {
        Row(Modifier.fillMaxWidth().background(LibraryBackground).statusBarsPadding().heightIn(min = 70.dp).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            if (back != null) ActionIcon(LibrarySymbol.Back, "返回", back)
            else Box(Modifier.size(36.dp).background(LibraryAccent, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                LibraryIcon(LibrarySymbol.Monitor, Modifier.size(23.dp), Color(0xff20331a))
            }
            Text(title, Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            action()
        }
    }
    @Composable private fun ActionIcon(symbol: LibrarySymbol, label: String, click: () -> Unit, tint: Color = LibraryMuted) {
        IconButton(onClick = click, enabled = !activity.isWorking(), modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
            LibraryIcon(symbol, tint = tint)
        }
    }
    @Composable private fun PlatformSwitch(platform: Int) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xff1d2320)).border(1.dp, LibraryLine, RoundedCornerShape(14.dp)).padding(4.dp)) {
            for (value in listOf(98, 88)) {
                val selected = platform == value
                Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (selected) Color(0xff344134) else Color.Transparent)
                    .selectable(selected, enabled = !activity.isWorking(), role = Role.Tab, onClick = { activity.selectPlatform(value) }),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    if (selected) Box(Modifier.padding(end = 8.dp).size(7.dp).background(LibraryAccent, RoundedCornerShape(2.dp)))
                    Text("PC-$value", fontFamily = FontFamily.Monospace, color = if (selected) Color(0xffe2f4d9) else LibraryMuted, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    @Composable private fun Home(platform: Int, query: String, queryChanged: (String) -> Unit, filter: Int, filterChanged: (Int) -> Unit, list: LazyListState,panelState:androidx.compose.runtime.saveable.SaveableStateHolder) {
        val screen=LibraryPage.from(page)
        val pending=activity.gameEntries().filter { platform==98 && !it.startupReady }
        val back: (() -> Unit)? = screen.parent?.let { parent -> { page=parent } }
        Scaffold(modifier = Modifier.imePadding(), containerColor = LibraryBackground, contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
            Header(if(screen==LibraryPage.Games)"NEC Mobile" else screen.title, back, action = {
                if (page == "library") FilledTonalButton(shape = RoundedCornerShape(12.dp), onClick = { activity.addGame() }, enabled = !activity.isWorking(), contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                    LibraryIcon(LibrarySymbol.Plus, Modifier.size(18.dp)); Spacer(Modifier.width(5.dp)); Text("添加游戏")
                }
            })
        }, bottomBar = {
            LibraryBar(screen,!activity.isWorking(),pending.size,update.available){page=it}
        }) { padding ->
            panelState.SaveableStateProvider("phone/"+page+"/"+platform) {
                val content=Modifier.padding(padding)
                when (screen) {
                    LibraryPage.Settings -> PlatformSettings(platform,content)
                    LibraryPage.Updates -> Updates(content)
                    LibraryPage.Storage -> Storage(content)
                    LibraryPage.Recent -> ProgressPage(platform,content)
                    LibraryPage.Manage -> ManagementPage(platform,pending,content)
                    LibraryPage.Games -> Games(platform,query,queryChanged,filter,filterChanged,list,content)
                }
            }
        }
    }
    @Composable private fun ProgressPage(platform:Int,modifier:Modifier) {
        val played=activity.gameEntries().filter{it.played>0 || activity.hasSession(it.id)}.sortedByDescending{it.played}
        LazyColumn(modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,4.dp,18.dp,22.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)){
            item { PlatformSwitch(platform) }
            if(activity.isWorking())item { Working() }
            item { Text("最近游玩 · "+played.size,style=MaterialTheme.typography.titleMedium) }
            if(played.isEmpty())item {
                Text("开始游戏后，这里会显示上次画面和游玩进度。",color=LibraryMuted)
                TextButton({page="library"}){Text("前往游戏库")}
            }
            items(played,key={it.id}){ game ->
                val canResume=activity.hasSession(game.id)
                val slots=remember(game.id){activity.slotsFor(game)}
                var expanded by rememberSaveable(game.id){mutableStateOf(false)}
                Group {
                    Row(Modifier.fillMaxWidth().clickable(enabled=!activity.isWorking()){activity.manage(game)}.padding(13.dp),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        SessionPreview(slots,StateSlots.AUTO,revision){MediaBadge(game)}
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Text(game.name,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
                            Text("累计 "+PlayTime.format(game.playTimeMillis),style=MaterialTheme.typography.bodySmall,color=LibraryMuted)
                        }
                    }
                    HorizontalDivider(color=LibraryLine)
                    Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),horizontalArrangement=Arrangement.SpaceBetween){
                        TextButton({expanded=!expanded},enabled=!activity.isWorking()){Text(if(expanded)"收起存档" else "查看存档")}
                        TextButton({activity.playOrContinue(game)},enabled=!activity.isWorking()){
                            LibraryIcon(LibrarySymbol.Play,Modifier.size(16.dp));Spacer(Modifier.width(6.dp))
                            Text(if(canResume)"继续游戏" else "启动游戏")
                        }
                    }
                    if(expanded){
                        HorizontalDivider(color=LibraryLine)
                        SavedGames(activity,game,revision)
                    }
                }
            }
        }
    }
    @Composable private fun ManagementPage(platform:Int,pending:List<GameLibrary.Game>,modifier:Modifier) {
        LazyColumn(modifier.fillMaxSize(),contentPadding=PaddingValues(18.dp,4.dp,18.dp,22.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)){
            item { PlatformSwitch(platform) }
            if(activity.isWorking())item { Working() }
            item { Section("导入与维护") {
                SettingRow(LibrarySymbol.Plus,"添加游戏","镜像、ZIP 或游戏目录"){activity.addGame()}
                HorizontalDivider(color=LibraryLine)
                SettingRow(LibrarySymbol.Folder,"恢复游戏备份","从 .necsave 还原成独立副本"){activity.restoreBackup()}
                HorizontalDivider(color=LibraryLine)
                SettingRow(LibrarySymbol.Hard,"存储清理","查看占用和存档引用"){page="storage"}
            } }
            item { Text("待配置 · "+pending.size,style=MaterialTheme.typography.titleMedium) }
            if(pending.isEmpty())item { Text(if(platform==98)"当前没有待配置的游戏" else "PC-88 游戏可在详情的磁盘页设置默认盘位。",color=LibraryMuted) }
            items(pending,key={it.id}){game ->
                Group {
                    SettingRow(LibrarySymbol.Floppy,game.name,game.startupHint.ifBlank{"需要确认启动环境"}){activity.manage(game)}
                    HorizontalDivider(color=LibraryLine)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly){
                        TextButton({activity.gameAction(game,"append")},enabled=!activity.isWorking()){Text("追加磁盘")}
                        TextButton({openLaunch(game,true)},enabled=!activity.isWorking()){Text("启动环境与盘位")}
                    }
                }
            }
        }
    }
    private fun mediaType(game: GameLibrary.Game): Int {
        val hard = game.media.any { GameLibrary.hardDisk(it) }
        val floppy = game.media.any { !GameLibrary.hardDisk(it) }
        return if (hard && floppy) 3 else if (hard) 2 else 1
    }
    private fun mediaInfo(game: GameLibrary.Game): String {
        val types = listOf("", "软盘", "硬盘", "混合介质")
        val formats = game.media.map { it.file.extension.uppercase() }.distinct().joinToString(" / ")
        val disks = game.media.sumOf { it.titles.size }
        return listOf(types[mediaType(game)], formats, if (disks > 1) "$disks 张盘" else "",
            if(game.cds.isNotEmpty())"CD-ROM × "+game.cds.size else "").filter { it.isNotEmpty() }.joinToString(" · ")
    }
    @Composable private fun Games(platform: Int, query: String, queryChanged: (String) -> Unit, filter: Int, filterChanged: (Int) -> Unit, list: LazyListState, modifier: Modifier) {
        val all = activity.gameEntries()
        var favorites by rememberSaveable(platform) { mutableStateOf(false) }
        var category by rememberSaveable(platform) { mutableStateOf("") }
        val categories = all.map { it.category }.filter { it.isNotEmpty() }.distinct().sorted()
        val activeCategory = category.takeIf { it in categories }.orEmpty()
        val visible = all.filter { game ->
            (!favorites || game.favorite) && (activeCategory.isEmpty() || game.category==activeCategory) &&
                (filter == 0 || mediaType(game) == filter) && (game.name.contains(query.trim(), true) ||
                    game.media.any { it.name.contains(query.trim(), true) } || game.cds.any { it.name.contains(query.trim(),true) })
        }
        val recent = all.firstOrNull { it.played > 0 && activity.hasSession(it.id) }
        val types = if (platform == 88) listOf("全部类型", "软盘") else listOf("全部类型", "软盘", "硬盘", "混合介质")
        LazyColumn(modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(20.dp, 3.dp, 20.dp, 20.dp)) {
            item("platform") { PlatformSwitch(platform); Spacer(Modifier.height(12.dp)) }
            if (activity.isWorking()) item("progress") { Working(); Spacer(Modifier.height(16.dp)) }
            if (recent != null && query.isBlank() && !favorites && activeCategory.isEmpty() && filter==0) item("recent") {
                Group { SettingRow(LibrarySymbol.Play,"继续游戏",recent.name){activity.continueSession(recent)} }
                Spacer(Modifier.height(12.dp))
            }
            item("search") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if(favorites)"我的收藏" else "全部游戏", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text(if (visible.size == all.size) "${all.size} 款" else "${visible.size} / ${all.size} 款", color = LibraryMuted, fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, queryChanged, singleLine = true, placeholder = { Text("搜索游戏") }, leadingIcon = { LibraryIcon(LibrarySymbol.Search, tint = LibraryMuted) },
                        trailingIcon = { if (query.isNotEmpty()) ActionIcon(LibrarySymbol.Close, "清除搜索", { queryChanged("") }) },
                        enabled = !activity.isWorking(), shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = LibrarySurface, focusedContainerColor = LibrarySurface))
                    Surface(shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, if (filter == 0) LibraryLine else Color(0xff50674b)), color = if (filter == 0) LibrarySurface else Color(0xff2b392d)) {
                        ActionIcon(LibrarySymbol.Filter, "按镜像类型筛选", { showChoices("镜像类型", types.toTypedArray(), filter, IntConsumer { filterChanged(it) }) }, if (filter == 0) LibraryMuted else LibraryAccent)
                    }
                }
                if(all.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    FilterChip(!favorites && activeCategory.isEmpty() && filter==0,{favorites=false;category="";filterChanged(0)},{Text("全部")})
                    FilterChip(favorites,{favorites=!favorites},{Text("收藏")})
                    categories.forEach { title ->
                        FilterChip(title==activeCategory,{category=if(title==activeCategory) "" else title},{Text(title)})
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            items(visible, key = { it.id }) { GameRow(it) }
            if (visible.isEmpty()) item("empty") {
                if(all.isEmpty()) Button(onClick=activity::addGame,enabled=!activity.isWorking(),modifier=Modifier.fillMaxWidth().padding(vertical=16.dp)){Text("导入第一款游戏")}
                else Text("没有符合条件的游戏", Modifier.fillMaxWidth().padding(vertical=26.dp),color=LibraryMuted)
            }
        }
    }
    @Composable private fun MediaBadge(game: GameLibrary.Game, large: Boolean = false) {
        val image = activity.artwork(game.id)
        val floppy = mediaType(game) == 1
        Box(Modifier.size(if (large) 54.dp else 43.dp).clip(RoundedCornerShape(11.dp)).background(if (floppy) Color(0xff383930) else Color(0xff303b35)), contentAlignment = Alignment.Center) {
            if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else LibraryIcon(if (floppy) LibrarySymbol.Floppy else LibrarySymbol.Hard, Modifier.size(if (large) 28.dp else 22.dp), if (floppy) Color(0xffd6cca5) else Color(0xffbad2c0))
        }
    }
    @Composable private fun GameRow(game: GameLibrary.Game) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 70.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(enabled = !activity.isWorking()) { activity.manage(game) }.padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    MediaBadge(game)
                    Column(Modifier.weight(1f)) {
                        Text((if(game.favorite)"★ " else "")+game.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if(game.category.isNotEmpty())Text(game.category,color=LibraryAccent,style=MaterialTheme.typography.labelSmall)
                        val needsSetup=activity.currentPlatform()==98 && !game.startupReady
                        Text(if(needsSetup)"待配置 · "+game.startupHint.ifEmpty{"确认盘位"} else mediaInfo(game),
                            color=if(needsSetup)Color(0xffffce7c) else LibraryMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (game.playTimeMillis > 0) Text("游玩 ${PlayTime.format(game.playTimeMillis)}", color = LibraryMuted, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Box(contentAlignment = Alignment.Center) {
                    Box(Modifier.size(36.dp).background(Color(0xff2e3b30), RoundedCornerShape(18.dp)))
                    ActionIcon(LibrarySymbol.Play, "启动 ${game.name}", { activity.start(game) }, LibraryAccent)
                }
            }
            HorizontalDivider(color = LibraryLine)
        }
    }
    @Composable private fun Working() {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(activity.progressText(), color = LibraryAccent, style = MaterialTheme.typography.bodySmall)
        }
    }
    @Composable private fun Group(content: @Composable ColumnScope.() -> Unit) {
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(if(desktop)3.dp else 15.dp), color = LibrarySurface, border = BorderStroke(1.dp, LibraryLine)) { Column(content = content) }
    }
    @Composable private fun SettingRow(symbol: LibrarySymbol, title: String, subtitle: String = "", value: String = "", click: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable(enabled = !activity.isWorking(), onClick = click).heightIn(min = 60.dp).padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LibraryIcon(symbol, tint = LibraryAccent)
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = LibraryMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodySmall, color = LibraryMuted)
            LibraryIcon(LibrarySymbol.Next, Modifier.size(16.dp), LibraryMuted)
        }
    }
    @Composable private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(title, fontSize = 14.sp, color = LibraryAccent)
            Group(content)
        }
    }
    private val settingGroups=listOf("系统资源","音频","帮助","外观")
    @Composable private fun PlatformSettings(platform: Int, modifier: Modifier) {
        var group by rememberSaveable { mutableIntStateOf(0) }
        BoxWithConstraints(modifier.fillMaxSize()){
            if(desktop && maxWidth>=465.dp && maxHeight<maxWidth*.75f){
                Row(Modifier.fillMaxSize()){
                    Column(Modifier.width(94.dp).fillMaxHeight().background(DeskPaper)
                        .verticalScroll(rememberScrollState()).padding(vertical=6.dp)){
                        settingGroups.forEachIndexed{i,label->
                            Text(label,Modifier.fillMaxWidth().selectable(group==i,role=Role.Tab,onClick={group=i})
                                .background(if(group==i)MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                .padding(horizontal=12.dp,vertical=8.dp),
                                color=if(group==i)LibraryAccent else LibraryText,fontSize=14.sp)
                        }
                    }
                    VerticalDivider(color=LibraryLine)
                    key(group){Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)){
                        SettingsGroup(group,platform)
                    }}
                }
            }else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=if(desktop)14.dp else 20.dp)
                .padding(top=if(desktop)12.dp else 3.dp,bottom=20.dp),verticalArrangement=Arrangement.spacedBy(if(desktop)13.dp else 19.dp)){
                if(!desktop){
                    PlatformSwitch(platform)
                }
                if(activity.isWorking())Working()
                settingGroups.indices.forEach{SettingsGroup(it,platform)}
            }
        }
    }
    @Composable private fun SettingsGroup(group:Int, platform:Int){
        when(group){
            0 -> Section("系统资源") {
                if(desktop) SettingRow(LibrarySymbol.Folder,"恢复游戏备份","从 .necsave 恢复为新副本"){activity.restoreBackup()}
                SettingRow(LibrarySymbol.Chip, "系统 ROM / 字库", "导入 PC-$platform 平台资源") { activity.openPlatformSetting("rom") }
                if (platform == 98) {
                    HorizontalDivider(color = LibraryLine)
                    SettingRow(LibrarySymbol.Hard, "DOS 系统模板", "用于创建 DOS 游戏硬盘") { activity.openPlatformSetting("dos") }
                }
            }
            1 -> Section("音频 · 所有游戏") {
                SettingRow(LibrarySymbol.Audio, "MIDI 音色库", "已内置通用音色，也可换用自己的音色库") { activity.openPlatformSetting("midi") }
                HorizontalDivider(color = LibraryLine)
                SettingRow(LibrarySymbol.Audio, "手机音频输出", "采样率与缓冲", "跟随系统") { activity.openPlatformSetting("audio") }
            }
            2 -> Section("帮助") {
                if(!desktop) SettingRow(LibrarySymbol.Book,"最近更新",update.status.ifEmpty{"版本记录与更新检查"}){openUpdates()}
                SettingRow(LibrarySymbol.Monitor,"实机展厅","旋转机身，点选部件"){ exhibit=true }
                HorizontalDivider(color=LibraryLine)
                SettingRow(LibrarySymbol.Book, "新手引导", "导入、换盘、操作与存档") { openGuide() }
                HorizontalDivider(color = LibraryLine)
                SettingRow(LibrarySymbol.Book, "来源与许可") { activity.openPlatformSetting("license") }
                HorizontalDivider(color = LibraryLine)
                SettingRow(LibrarySymbol.Monitor,"关于 NEC Mobile","作者与版本"){about=true}
            }
            3 -> Section("外观"){
                SettingRow(LibrarySymbol.Settings,"自定义工具球","选择八个方位的按键与操作"){activity.configureToolRing()}
                HorizontalDivider(color=LibraryLine)
                SettingRow(LibrarySymbol.Library,"主界面",value=if(desktop)"电脑桌面" else "经典列表"){
                    showChoices("主界面",arrayOf("经典列表","电脑桌面"),if(desktop)1 else 0){index->
                        desktop=index==1;preferences.edit().putBoolean("desktop",desktop).apply()
                    }
                }
            }
        }
    }
    @Composable private fun Storage(modifier: Modifier) {
        StorageManager(activity,storageUsage,storageMessage,storageCompleted,desktop,modifier)
    }
    @Composable private fun Updates(modifier: Modifier) {
        val prefs=ReleaseUpdates.prefs(activity)
        var enabled by remember { mutableStateOf(prefs.getBoolean("enabled",true)) }
        var mirror by remember { mutableStateOf(prefs.getString("feed","").orEmpty()) }
        var notes by remember { mutableStateOf<List<Pair<String, List<String>>>?>(null) }
        var loadError by remember { mutableStateOf("") }
        LaunchedEffect(Unit) {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = activity.assets.open("updates/changelog.md").bufferedReader(Charsets.UTF_8).use { it.readText() }
                    text.split(Regex("(?m)^## +")).drop(1).map { section ->
                        val lines = section.lines()
                        lines.first().trim().substringBefore(" ·") to lines.drop(1).filter { it.isNotBlank() }.map { it.trim().removePrefix("- ").replace("**", "") }
                    }
                }
            }
            notes = result.getOrDefault(emptyList())
            loadError = result.exceptionOrNull()?.localizedMessage ?: ""
        }
        LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(19.dp)) {
            item {
                Text("当前版本 ${BuildConfig.VERSION_NAME}", color = LibraryMuted, style = MaterialTheme.typography.bodySmall)
            }
            if (notes == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            item { Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) { Text("联网自动检查",Modifier.weight(1f)); Switch(enabled,{enabled=it; activity.enableUpdates(it)}) }
                if(update.status.isNotBlank()) Text(update.status,color=if(update.failed) MaterialTheme.colorScheme.error else LibraryAccent)
                if(update.checked>0) {
                    val at=java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT).format(java.util.Date(update.checked))
                    Text(listOf(update.source,"上次检查 $at").filter { it.isNotBlank() }.joinToString(" · "),style=MaterialTheme.typography.bodySmall,color=LibraryMuted)
                }
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick={activity.checkUpdates(true)},enabled=!checkingUpdates){Text(if(checkingUpdates)"检查中…" else "检查更新")}
                    val download=update.download
                    if(download.isNotEmpty()) Button(onClick={activity.openDownload(download)}){Text("下载 APK")}
                }
                val alternate=update.mirror
                if(alternate.isNotEmpty()) TextButton(onClick={activity.openDownload(alternate)}){Text("备用下载")}
                if(enabled && !update.notifications) {
                    Text("系统通知未开启，发现新版本时仍会在应用内提示。",style=MaterialTheme.typography.bodySmall,color=LibraryMuted)
                    TextButton(onClick={activity.allowUpdateNotifications()}){Text("启用系统更新提醒")}
                }
                var sources by remember { mutableStateOf(false) }
                TextButton(onClick={sources=!sources}){Text("更新源与通知")}
                if(sources) {
                    Text("默认使用 GitHub Release，连接失败时尝试官网。可优先使用发行方提供的 HTTPS 镜像清单。",style=MaterialTheme.typography.bodySmall)
                    OutlinedTextField(mirror,{mirror=it},singleLine=true,label={Text("镜像清单 URL（可留空）")},modifier=Modifier.fillMaxWidth())
                    TextButton(onClick={prefs.edit().putString("feed",mirror.trim()).apply();activity.checkUpdates(true)},enabled=!checkingUpdates && (mirror.isBlank()||ReleaseUpdates.https(mirror.trim()))){Text("保存并检查")}
                    if(enabled && update.notifications) Text("系统更新提醒已开启",style=MaterialTheme.typography.bodySmall,color=LibraryMuted)
                }
            } }
            if (loadError.isNotEmpty()) item { Text("更新日志读取失败 · $loadError", color = MaterialTheme.colorScheme.error) }
            items(notes.orEmpty(), key = { it.first }) { (version, paragraphs) ->
                Section(version) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        }
    }
    @Composable private fun Management(game: GameLibrary.Game, platform: Int) {
        val focus = LocalFocusManager.current
        var name by rememberSaveable(game.id, game.name) { mutableStateOf(game.name) }
        var mode by rememberSaveable(game.id, game.mode) { mutableIntStateOf(game.mode) }
        val models = MachineOptions.all(platform).firstOrNull { it.key == "np2kai_model" }
        var model by rememberSaveable(game.id, game.machineOptions["np2kai_model"]) { mutableStateOf(models?.value(game.machineOptions, game.mode) ?: "") }
        var muted by rememberSaveable(game.id, game.machineOptions["output_volume"]) { mutableStateOf(game.machineOptions["output_volume"] == "0") }
        val valid = name.trim().isNotEmpty() && name.length <= 80 && !activity.isWorking()
        var panel by rememberSaveable(game.id){mutableStateOf(GamePanel.Overview)}
        val scrolls=GamePanel.entries.map { key(game.id,it){rememberScrollState()} }
        val pending=platform==98 && !game.startupReady
        val session=activity.hasSession(game.id)
        Scaffold(modifier = Modifier.imePadding(), containerColor = LibraryBackground, contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
            Column {
                if(!desktop) Header(if(panel==GamePanel.Overview)"游戏详情" else game.name, { managementGame = null })
                GamePanelBar(panel,!activity.isWorking()){focus.clearFocus();panel=it}
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(scrolls[panel.ordinal]).padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                if (activity.isWorking()) Working()
                when(panel){
                    GamePanel.Overview -> GameOverview(game,platform,pending,session)
                    GamePanel.Media -> GameMedia(game,platform)
                    GamePanel.Files -> GameFiles(game)
                    GamePanel.Options -> {
                        Section("基本配置") {
                            Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedTextField(name, { name = it }, label = { Text("显示名称") }, singleLine = true, isError = name.isBlank() || name.length > 80,
                                    modifier = Modifier.fillMaxWidth(), enabled = !activity.isWorking())
                                if (platform == 88) SettingChoice("机器模式", MachineOptions.PC88_BOOT_MODES[mode], MachineOptions.PC88_BOOT_MODES.toList()) { mode = it }
                                else if (models != null) SettingChoice("机器模式", model, models.names.toList()) { model = models.values[it] }
                                SettingChoice("游戏音频", if (muted) "静音" else "正常输出", listOf("正常输出", "静音")) { muted = it == 1 }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(shape = RoundedCornerShape(12.dp), onClick = { focus.clearFocus(); activity.saveProfile(game, name, mode, model, muted, false) }, enabled = valid, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("保存配置") }
                            Button(shape = RoundedCornerShape(12.dp), onClick = { focus.clearFocus(); activity.saveProfile(game, name, mode, model, muted, true) }, enabled = valid, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Text("保存并启动")
                            }
                        }
                        GameOptions(game,platform)
                    }
                }
            }
        }
    }

    @Composable private fun GameOverview(game:GameLibrary.Game,platform:Int,pending:Boolean,session:Boolean) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    MediaBadge(game, true)
                    Column(Modifier.weight(1f)) {
                        Text(game.name, fontSize = 25.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
                        Text("PC-$platform · ${mediaInfo(game)}", color = LibraryMuted, style = MaterialTheme.typography.bodySmall)
                        Text("累计游玩 ${PlayTime.format(game.playTimeMillis)}", color = LibraryMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                var editing by remember(game.id) { mutableStateOf(false) }
                var tag by remember(game.id,game.category) { mutableStateOf(game.category) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                    FilterChip(game.favorite,{activity.organize(game,!game.favorite,game.category)},
                        {Text(if(game.favorite) "★ 已收藏" else "☆ 收藏")},enabled=!activity.isWorking())
                    AssistChip({editing=true},{Text(game.category.ifEmpty{"设置分类"},maxLines=1,overflow=TextOverflow.Ellipsis)},enabled=!activity.isWorking())
                }
                if(editing)AlertDialog(onDismissRequest={editing=false},title={Text("游戏分类")},
                    text={OutlinedTextField(tag,{tag=it.take(24)},singleLine=true,label={Text("分类名 · 留空移除")})},
                    confirmButton={TextButton({editing=false;activity.organize(game,game.favorite,tag)}){Text("保存")}},
                    dismissButton={TextButton({editing=false;tag=game.category}){Text("取消")}})
                Button(onClick={activity.playOrContinue(game)},enabled=!activity.isWorking(),
                    shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().heightIn(min=50.dp)){
                    LibraryIcon(if(pending && !session)LibrarySymbol.Settings else LibrarySymbol.Play,Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if(session)"继续上次游戏" else if(pending)"准备启动环境" else "启动游戏")
                }
                Section(if(pending)"待配置" else "启动方式"){
                    SettingRow(LibrarySymbol.Hard,if(platform==98)"启动环境与盘位" else "默认盘位",
                        if(pending)game.startupHint.ifBlank{"需要确认启动盘"} else mediaSummary(game)){openLaunch(game,true)}
                    if(pending)SettingRow(LibrarySymbol.Plus,"追加磁盘 / 补齐缺盘","保留原盘与存档"){activity.gameAction(game,"append")}
                    if(session)SettingRow(LibrarySymbol.Play,"重新启动","从当前盘位重新开机"){activity.restartGame(game)}
                }
                Section("游戏进度"){SavedGames(activity,game,revision)}
                Group{SettingRow(LibrarySymbol.Book,"截图相册"){activity.gameAction(game,"album")}}
    }

    @Composable private fun GameOptions(game:GameLibrary.Game,platform:Int) {
                Section("设备与操作") {
                    if(platform==98){
                        SettingRow(LibrarySymbol.Chip,"智能内存建议",if(game.memoryMb>0) "${game.memoryMb} MB · ${game.memoryReason}" else "检查游戏需要的扩展内存"){activity.gameAction(game,"memory")}
                    }
                    SettingRow(LibrarySymbol.Settings,"本游戏按键布局","单独设置工具球八个方向"){activity.gameAction(game,"layout")}
                    HorizontalDivider(color = LibraryLine)
                    SettingRow(LibrarySymbol.Chip, "完整机器设置", "CPU、内存、音源、混音器与画面") { openSettings(game) }
                    if (platform == 98) {
                        HorizontalDivider(color = LibraryLine)
                        SettingRow(LibrarySymbol.Book, "字库设置 · BMP / ROM") { activity.gameAction(game, "font") }
                    }
                }
    }

    @Composable private fun GameMedia(game:GameLibrary.Game,platform:Int) {
                Section("启动与盘位") {
                    SettingRow(LibrarySymbol.Hard, if(platform==98)"启动环境与盘位" else "默认盘位",mediaSummary(game)){openLaunch(game,true)}
                    if(platform==98)SettingRow(LibrarySymbol.Book,"启动诊断",game.startupHint.ifEmpty{"检查盘组、驱动和内存需求"}){activity.gameAction(game,"inventory")}
                    SettingRow(LibrarySymbol.Plus,"追加磁盘 / 补齐缺盘","镜像、ZIP 或文件夹，保留原盘与存档"){activity.gameAction(game,"append")}
                    SettingRow(LibrarySymbol.Folder,"管理磁盘文件","导出磁盘副本或添加存档盘"){activity.gameAction(game,"files")}
                }
                if(game.cds.isNotEmpty())Section("CD-ROM · 只读") {
                    game.cds.forEach { disc ->
                        SettingRow(LibrarySymbol.Hard,disc.label(),
                            (if(disc.cue==game.cd)"默认光盘" else "备用光盘")+" · "+disc.parts+" 个 BIN · "+
                                android.text.format.Formatter.formatFileSize(activity,disc.bytes)){openLaunch(game,true)}
                    }
                }
                Section("关联镜像 · "+game.media.size) {
                    game.media.forEachIndexed { index, disk ->
                        if (index > 0) HorizontalDivider(color = LibraryLine)
                        Row(Modifier.fillMaxWidth().padding(start = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            LibraryIcon(if (GameLibrary.hardDisk(disk)) LibrarySymbol.Hard else LibrarySymbol.Floppy, tint = LibraryMuted)
                            Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
                                Text(disk.name, style = MaterialTheme.typography.bodyMedium)
                                val role=game.roles[disk.file.name].orEmpty()
                                if(role.isNotEmpty())Text(role,color=LibraryAccent,style=MaterialTheme.typography.labelSmall)
                                if (disk.titles.size > 1) Text("含 ${disk.titles.size} 张内嵌盘", style = MaterialTheme.typography.bodySmall, color = LibraryMuted)
                            }
                            ActionIcon(LibrarySymbol.More, "管理磁盘 ${disk.name}", { activity.diskActions(game, disk) })
                        }
                    }
                }
    }

    @Composable private fun GameFiles(game:GameLibrary.Game) {
                Section("备份与相册") {
                    SettingRow(LibrarySymbol.Book,"截图相册","查看本游戏的原始画面"){activity.gameAction(game,"album")}
                    SettingRow(LibrarySymbol.Folder,"备份完整游戏","含磁盘、进度和设置，仅限自用"){activity.gameAction(game,"backup")}
                }
                Section("资源维护") {
                    SettingRow(LibrarySymbol.Book, "修复磁盘名称编码", "GBK → Shift_JIS") { activity.gameAction(game, "encoding") }
                    HorizontalDivider(color = LibraryLine)
                    SettingRow(LibrarySymbol.Folder, "导入本游戏固件 / 字库") { activity.chooseGameResources(game) }
                }
                OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { activity.gameAction(game, "remove") }, enabled = !activity.isWorking(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("移除游戏", color = MaterialTheme.colorScheme.error) }
    }
    @Composable private fun ImportSheet(platform:Int){
        val plan=importPlan
        val enabled=!activity.isWorking()
        Sheet("添加游戏",{if(enabled){importOpen=false;activity.cancelImport()}}){
            if(plan==null){
                Text("导入至 PC-$platform",color=LibraryMuted)
                Button(onClick={activity.chooseGameSource(false,manualName)},enabled=enabled,modifier=Modifier.fillMaxWidth()){Text("选文件")}
                Text("可选游戏 ZIP，或一次选择同一游戏的多张磁盘镜像。",style=MaterialTheme.typography.bodySmall,color=LibraryMuted)
                if(platform==98)Text("光盘游戏请选择整个文件夹，或同时选中引导盘、CUE 和全部 BIN。配套字库可随文件夹或 ZIP 导入。",
                    style=MaterialTheme.typography.bodySmall,color=LibraryMuted)
                OutlinedButton(onClick={activity.chooseGameSource(true,manualName)},enabled=enabled,modifier=Modifier.fillMaxWidth()){Text("选文件夹")}
                TextButton(onClick=activity::restoreBackup,enabled=enabled){Text("从游戏备份恢复")}
                Row(verticalAlignment=Alignment.CenterVertically){Text("导入前修改游戏名",Modifier.weight(1f));Switch(manualName,{manualName=it},enabled=enabled)}
            }else{
                Text(plan.title,style=MaterialTheme.typography.titleMedium)
                if(plan.optical.present())Text("发现 "+(plan.images-plan.optical.count())+" 张磁盘和 "+plan.optical.count()+" 张光盘，将自动选择引导盘。")
                else if(plan.images>0)Text("发现 ${plan.images} 个磁盘镜像，将作为一款游戏添加。")
                if(plan.programs>0)Text("发现 ${plan.programs} 个 DOS 启动文件。")
                if(manualName && plan.images>0)OutlinedTextField(importName,{importName=it.take(80)},singleLine=true,label={Text("游戏名称")},enabled=enabled)
                val name=if(manualName)importName.trim() else plan.title
                if(plan.images>0)Button(onClick={activity.acceptImport(false,name)},enabled=enabled&&name.isNotEmpty()){Text(if(plan.mixed())"使用磁盘镜像" else "添加到游戏库")}
                if(plan.programs>0 && !plan.optical.present())OutlinedButton(onClick={activity.acceptImport(true,name)},enabled=enabled&&name.isNotEmpty()){Text("建立 DOS 游戏硬盘")}
            }
            if(!enabled)Working()
        }
    }
    @Composable private fun Sheet(title: String, dismiss: () -> Unit, footer:(@Composable ()->Unit)?=null, content: @Composable ColumnScope.() -> Unit) {
        if(desktop){
            androidx.compose.ui.window.Dialog(onDismissRequest={if(!activity.isWorking())dismiss()}){
                Column(Modifier.widthIn(max=510.dp).fillMaxWidth().heightIn(max=(LocalConfiguration.current.screenHeightDp*.86f).dp)
                    .background(DeskPage).border(1.dp,DeskInk).padding(1.dp)){
                    Row(Modifier.fillMaxWidth().heightIn(min=36.dp).background(DeskBlue).padding(start=10.dp,end=4.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Text(title,Modifier.weight(1f),color=Color.White,fontWeight=FontWeight.SemiBold)
                        IconButton(onClick=dismiss,enabled=!activity.isWorking(),modifier=Modifier.size(36.dp)){
                            LibraryIcon(LibrarySymbol.Close,Modifier.size(17.dp).semantics{contentDescription="关闭"},Color.White)
                        }
                    }
                    Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp).imePadding(),
                        verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
                    footer?.invoke()
                }
            }
            return
        }
        ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden || !activity.isWorking() }), dragHandle = null, sheetMaxWidth = 600.dp,
            containerColor = MaterialTheme.colorScheme.surfaceContainer, scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha=.65f)) {
            Column(Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * .88f).dp).imePadding()) {
              Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).padding(horizontal=19.dp,vertical=14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    ActionIcon(LibrarySymbol.Close, "关闭", dismiss)
                }
                content()
              }
              footer?.invoke()
            }
        }
    }
    private fun mediaSummary(game: GameLibrary.Game): String {
        val media = LaunchMedia.defaults(game)
        val base=media.hardDisk?.let { "硬盘 · ${label(game, it)}" } ?: "A · ${label(game, media.floppyA)}    B · ${label(game, media.floppyB)}"
        return base+(game.disc(media.cd)?.let { "    CD · "+it.name } ?: "")
    }
    private fun label(game: GameLibrary.Game, ref: LaunchMedia.Ref?): String {
        if (ref == null) return "空"
        return game.disk(ref.file)?.label(ref.index) ?: "磁盘已移除"
    }
    private fun same(first: LaunchMedia.Ref?, second: LaunchMedia.Ref?): Boolean =
        first != null && second != null && first.file == second.file && first.index == second.index

    @Composable private fun LaunchSheet(game: GameLibrary.Game, platform: Int) {
        var media by remember(game.id, defaultsOnly, game.startupInstance, game.startupSystem, game.hardDisk, game.first, game.second,game.cd) { mutableStateOf(LaunchMedia.defaults(game)) }
        var rememberMedia by remember(game.id) { mutableStateOf(true) }
        val needsBoot = media.floppyA==null && media.hardDisk==null
        var showBootSettings by remember(game.id) { mutableStateOf(defaultsOnly || needsBoot || !game.startupReady) }
        val floppies = remember(game.id, game.startupInstance, game.media.size) { GameLibrary.media(game).filter { !GameLibrary.hardDisk(it.disk) }.map { LaunchMedia.Ref(it.disk.file.name, it.index) to it.label() } }
        val disks = remember(game.id, game.media.size) { game.media.filter { GameLibrary.hardDisk(it) }.map { LaunchMedia.Ref(it.file.name, 0) to it.name } }
        Sheet(if (defaultsOnly && platform == 98) "启动环境与盘位" else if (defaultsOnly) "默认盘位" else "启动盘位",
            { if (!launching && !activity.isWorking()) launchGame = null },footer={
                Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp)){
                    if (launchError.isNotEmpty()) Text(launchError,color=MaterialTheme.colorScheme.error)
                    if (launching || activity.isWorking()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Button(onClick={
                        try {
                            media.validate(game,platform)
                            launchError=""
                            if(defaultsOnly)activity.saveDefaultMedia(game,media)
                            else{launching=true;activity.launch(game,media,rememberMedia)}
                        }catch(error:Exception){launchError=error.message?:"盘位有误"}
                    },enabled=!needsBoot && !launching && !activity.isWorking(),modifier=Modifier.fillMaxWidth()){
                        Text(if(defaultsOnly)"保存盘位" else "用当前盘位启动")
                    }
                }
            }) {
                Text(game.name, style = MaterialTheme.typography.titleMedium)
                if (platform == 98 && game.startupHint.isNotEmpty()) {
                    Text(game.startupHint, style=MaterialTheme.typography.bodySmall,
                        color=if(game.startupReady) LibraryMuted else MaterialTheme.colorScheme.error)
                    if(game.confirmedDisk.isNotEmpty() && media.hardDisk?.file==game.confirmedDisk)
                        Text("已反馈本盘可进入游戏",color=LibraryAccent)
                }
                if(needsBoot)Text(if(platform==98)"请选择软驱 A 的启动盘、硬盘，或准备系统盘。" else "请选择软驱 A 的启动盘。",color=LibraryAccent)
                MediaPicker("软驱 A", label(game, media.floppyA), floppies, !launching && !activity.isWorking()) { selected ->
                    if (same(selected, media.floppyB)) launchError = "这张盘已经放在软驱 B"
                    else {
                        val bootDevice = if (selected == null && media.hardDisk != null) "hdd" else media.bootDevice
                        media = LaunchMedia(selected, media.floppyB, media.hardDisk, bootDevice,media.cd)
                        launchError = ""
                    }
                }
                MediaPicker("软驱 B", label(game, media.floppyB), floppies, !launching && !activity.isWorking()) { selected ->
                    if (same(selected, media.floppyA)) launchError = "这张盘已经放在软驱 A"
                    else { media = LaunchMedia(media.floppyA, selected, media.hardDisk, media.bootDevice,media.cd); launchError = "" }
                }
                if (platform == 98) {
                    if(disks.isNotEmpty() || defaultsOnly) MediaPicker("硬盘槽", label(game, media.hardDisk), disks, !launching && !activity.isWorking()) { selected ->
                        val bootDevice = when {
                            selected == null -> "floppy"
                            media.floppyA == null -> "hdd"
                            else -> media.bootDevice
                        }
                        media = LaunchMedia(media.floppyA, media.floppyB, selected, bootDevice, media.cd)
                        launchError = ""
                    }
                    if(game.cds.isNotEmpty())MediaPicker("光驱",game.disc(media.cd)?.label()?:"空",
                        game.cds.map { LaunchMedia.Ref(it.cue,0) to it.label() },!launching && !activity.isWorking()){ selected ->
                        media=LaunchMedia(media.floppyA,media.floppyB,media.hardDisk,media.bootDevice,selected?.file.orEmpty())
                        launchError=""
                    }
                    if (media.hardDisk != null && media.floppyA != null) {
                        SettingChoice("引导设备", if (media.bootDevice == "hdd") "硬盘" else "软驱 A", listOf("硬盘", "软驱 A"), !launching && !activity.isWorking()) { index ->
                            media = LaunchMedia(media.floppyA, media.floppyB, media.hardDisk, if (index == 0) "hdd" else "floppy",media.cd)
                        }
                    }
                    if(showBootSettings) Text("A、B 为模拟软驱槽，DOS 盘符由游戏系统分配。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { showBootSettings = !showBootSettings }, enabled = !launching && !activity.isWorking()) {
                        Text(if (showBootSettings) "收起启动环境" else "调整启动环境")
                    }
                }
                if (platform == 98 && showBootSettings) {
                    BootSettings(activity,game,defaultsOnly,!launching && !activity.isWorking())
                }
                if (!defaultsOnly) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rememberMedia, onCheckedChange = { rememberMedia = it }, enabled = !launching)
                    Text("记住这次装盘")
                }
        }
    }
    @Composable private fun MediaPicker(title: String, selected: String, choices: List<Pair<LaunchMedia.Ref, String>>, enabled: Boolean, change: (LaunchMedia.Ref?) -> Unit) {
        var expanded by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(11.dp)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.width(60.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(when (title) { "软驱 A" -> "FDD A"; "软驱 B" -> "FDD B"; "光驱" -> "CD-ROM"; else -> "HDD" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall, color = LibraryMuted)
            }
            Box(Modifier.weight(1f)) {
                OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp)) { Text(selected, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 340.dp)) {
                    DropdownMenuItem(text = { Text("空") }, onClick = { change(null); expanded = false })
                    choices.forEach { (ref, text) -> DropdownMenuItem(text = { Text(text) }, onClick = { change(ref); expanded = false }) }
                }
            }
        }
    }
    @Composable private fun DosWizard(draft: DosLibrary.Draft) {
        var manual by remember(draft.game.id){mutableStateOf(manualName)}
        val original=remember(draft.game.id){draft.game.name.take(80)}
        var name by remember(draft.game.id){mutableStateOf(original)}
        var templateId by remember(draft.game.id) { mutableStateOf(activity.preferredDosTemplate()) }
        val selected = dosTemplates.firstOrNull { it.file.name == templateId } ?: dosTemplates.firstOrNull()
        var entry by remember(draft.game.id) { mutableStateOf(draft.executables.first()) }
        var directory by remember(draft.game.id) { mutableStateOf(entry.substringBeforeLast('/', "")) }
        var drive by remember(draft.game.id, selected?.file?.name) { mutableStateOf(selected?.defaultDrive ?: "A:") }
        var initialization by remember(selected?.file?.name) { mutableStateOf(selected?.autoexec ?: "@ECHO OFF\r\n") }
        var advanced by remember(selected?.file?.name) { mutableStateOf(selected?.builtin != true) }
        Sheet("建立 DOS 游戏硬盘", {
            if (!activity.isWorking()) { activity.discardDos(draft); dosDraft = null }
        }) {
                Row(verticalAlignment=Alignment.CenterVertically){Text("手动填写游戏名",Modifier.weight(1f));Switch(manual,{manual=it})}
                if(manual) OutlinedTextField(name,{name=it.take(80)},label={Text("游戏名称")},singleLine=true) else Text(original,style=MaterialTheme.typography.titleMedium)
                Text("${draft.entries.size} 个文件项目 · ${draft.bytes / 1048576} MB", style = MaterialTheme.typography.bodySmall)
                if (dosTemplates.isNotEmpty()) SettingChoice("启动环境", selected?.name ?: "选择模板", dosTemplates.map { it.name + " · " + it.info }) { templateId = dosTemplates[it].file.name }
                if (selected?.builtin == true) Text("已准备内置 DOS，将为这款游戏建立独立硬盘。", style = MaterialTheme.typography.bodySmall)
                else OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { activity.chooseDosTemplate() }, enabled = !activity.isWorking()) { Text("导入 DOS 系统 HDI") }
                if (selected?.builtin != true) selected?.let { Text(it.info, style = MaterialTheme.typography.bodySmall) }
                SettingChoice("启动文件", entry, draft.executables) { index -> entry = draft.executables[index]; directory = entry.substringBeforeLast('/', "") }
                TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "收起高级启动设置" else "高级启动设置") }
                if (advanced) {
                if (selected?.builtin == true) Text(selected.info, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(directory, onValueChange = { directory = it }, label = { Text("工作目录 · 空值为游戏根目录") }, modifier = Modifier.fillMaxWidth())
                SettingChoice("模板启动后的 DOS 盘符", drive, listOf("A:", "B:", "C:", "D:", "E:", "F:")) { drive = listOf("A:", "B:", "C:", "D:", "E:", "F:")[it] }
                OutlinedTextField(initialization, onValueChange = { initialization = it }, label = { Text("DOS 初始化命令") }, minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth())
                Text("保留模板的驱动初始化命令，按需删除旧游戏的自启动命令。游戏启动入口会在初始化后执行。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { activity.chooseDosTemplate() }, enabled = !activity.isWorking()) { Text("使用其他 DOS 系统 HDI") }
                }
                if (dosError.isNotEmpty()) Text(dosError, color = MaterialTheme.colorScheme.error)
                if (activity.isWorking()) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { activity.discardDos(draft); dosDraft = null }, enabled = !activity.isWorking(), modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(shape = RoundedCornerShape(12.dp), onClick = { draft.game.name=if(manual) name.trim() else original; selected?.let { activity.finishDos(draft, it, entry, directory, drive, initialization) } }, enabled = selected != null && (!manual || name.isNotBlank()) && !activity.isWorking(), modifier = Modifier.weight(1f)) { Text("建立硬盘") }
                }
        }
    }

    @Composable private fun Settings(game: GameLibrary.Game, platform: Int) {
        val draft = remember(game.id) { mutableStateMapOf<String, String>().apply { putAll(game.machineOptions) } }
        var mode by remember(game.id) { mutableIntStateOf(game.mode) }
        var fontSelection by remember(game.id) { mutableStateOf(game.fontSelection) }
        val expanded = remember(game.id) { mutableStateMapOf<Int, Boolean>() }
        LaunchedEffect(importedFont) { if (importedFont.isNotEmpty()) { fontSelection = importedFont; importedFont = "" } }
        Scaffold(modifier = Modifier.imePadding(), containerColor = LibraryBackground, contentWindowInsets = WindowInsets(0, 0, 0, 0), topBar = {
            if(desktop) Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically){
                Text(game.name,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                TextButton(onClick={activity.saveSettings(game,mode,HashMap(draft),fontSelection)},enabled=!activity.isWorking()){Text("保存")}
            } else Header("PC-$platform 系统设置", { settingsGame = null }, action = {
                TextButton(onClick = { activity.saveSettings(game, mode, HashMap(draft), fontSelection) }, enabled = !activity.isWorking()) { Text("保存") }
            })
        }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                item {
                    if(!desktop) Text(game.name, style = MaterialTheme.typography.titleLarge)
                    Text("独立保存 · 下次启动生效", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (activity.isWorking()) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (platform == 88) item {
                    SettingChoice("BASIC 模式", MachineOptions.PC88_BOOT_MODES[mode], MachineOptions.PC88_BOOT_MODES.toList()) { mode = it }
                }
                for ((group, title) in listOf(0 to "机器与 CPU", 4 to "兼容与 DIP-SW", 1 to "模拟音源", 2 to "混音器", 3 to "高级音源", 5 to "画面与布局", 6 to "手机输出与速度")) {
                    val options = MachineOptions.all(platform).filter { it.group == group }
                    if (options.isEmpty()) continue
                    val advanced = group == 3 || group == 4
                    item {
                        if (advanced) TextButton(onClick = { expanded[group] = !(expanded[group] ?: false) }) { Text(title + if (expanded[group] == true) "  −" else "  ＋") }
                        else Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    if (advanced && expanded[group] != true) continue
                    items(options, key = { it.key }) { option ->
                        val value = option.value(draft, mode)
                        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp), border = BorderStroke(1.dp, LibraryLine), color = LibrarySurface) {
                            Column(Modifier.padding(16.dp)) {
                                if (option.key == "m88_dipsw") {
                                    Dips(draft)
                                } else if (option.range()) {
                                    Text("${option.label} · ${option.display(value)}")
                                    Slider(value.toFloat(), { draft[option.key] = it.roundToInt().toString() }, valueRange = option.min.toFloat()..option.max.toFloat())
                                } else SettingChoice(option.label, option.display(value), option.names.toList()) { index -> draft[option.key] = option.values[index] }
                            }
                        }
                    }
                    if (group == 6) item {
                        OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { activity.openPlatformSetting("audio") }, modifier = Modifier.fillMaxWidth()) { Text("采样率与缓冲 · 所有游戏") }
                    }
                    if (group == 0 && platform == 98) item {
                        val base = draft["np2kai_clk_base"] ?: "2.4576 MHz"
                        val multiplier = draft["np2kai_clk_mult"] ?: "4"
                        val actual = base.substringBefore(" ").toDoubleOrNull()?.times(multiplier.toDoubleOrNull() ?: 4.0)
                        Text("CPU 实际频率 · %.4f MHz".format(actual ?: 9.8304), style = MaterialTheme.typography.bodySmall)
                    }
                }
                item {
                    Text("字库与固件", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    if (platform == 98) {
                        val ids = listOf("") + fontCandidates.map { it.id }
                        val names = listOf("自动按来源优先级选择") + fontCandidates.map { "${it.name} · ${it.source}" + if (it.error != null) " · ${it.error}" else "" }
                        SettingChoice("本游戏字库", names.getOrElse(ids.indexOf(fontSelection)) { "所选字库已移除" }, names) { fontSelection = ids[it] }
                        OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { activity.chooseGameFont(game) }, modifier = Modifier.fillMaxWidth()) { Text("导入并手选字库") }
                    }
                    OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { activity.chooseGameResources(game) }, modifier = Modifier.fillMaxWidth()) { Text("导入本游戏固件 / PC-88 字库") }
                    if (game.lastMachineInfo.isNotEmpty()) {
                        Text("上次启动实际配置", style = MaterialTheme.typography.labelLarge)
                        Text(game.lastMachineInfo, style = MaterialTheme.typography.bodySmall)
                    }
                }
                item {
                    Text("退出与切到后台时自动保存会话，再次启动可选择继续游戏或重新启动。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    @Composable private fun Dips(draft: MutableMap<String, String>) {
        val value = draft["m88_dipsw"]?.toIntOrNull() ?: 1829
        val labels = listOf("启动模式" to listOf("终端", "BASIC"), "每行字符" to listOf("80 字", "40 字"),
            "画面行数" to listOf("25 行", "20 行"), "S 参数" to listOf("启用", "禁用"),
            "DEL 接收" to listOf("处理", "忽略"), "校验方式" to listOf("有校验", "无校验"),
            "奇偶指定" to listOf("偶数", "奇数"), "数据位" to listOf("8 位", "7 位"),
            "停止位" to listOf("2 位", "1 位"), "X 参数" to listOf("启用", "禁用"),
            "通信方式" to listOf("半双工", "全双工"), "软盘引导" to listOf("自动", "关闭"))
        Text("DIP-SW · 0x%03X".format(value), style = MaterialTheme.typography.titleSmall)
        labels.forEachIndexed { bit, (name, choices) ->
            val index = (value shr bit) and 1
            SettingChoice(name, choices[index], choices) { selected ->
                draft["m88_dipsw"] = ((value and (1 shl bit).inv()) or (selected shl bit)).toString()
            }
        }
        TextButton(onClick = { draft["m88_dipsw"] = "1829" }) { Text("恢复 0.25 默认 DIP") }
    }
}
