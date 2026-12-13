package org.necmobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun BootSettings(activity: MainActivity, game: GameLibrary.Game, defaults: Boolean, enabled: Boolean) {
    val targets = game.media.filter { game.generatedMedia[it.file.name]?.role == "installer" }
    val sources = game.media.filter { !game.generatedMedia.containsKey(it.file.name) }
    val floppies = sources.filterNot { GameLibrary.hardDisk(it) }
    val available = remember { BootEnvironment.SYSTEMS.filter { BootEnvironment.hasSystem(activity, it) } }
    val systems = available.filter {
        (it != "installed" || targets.isNotEmpty()) && (it != "install" || floppies.isNotEmpty())
    }
    val memoryDrivers = remember { BootEnvironment.hasMemoryDrivers(activity) }
    // Restore the saved values as one draft. A previous installer command cannot
    // silently become the entry of the installed game, or vice versa.
    val saved = BootEnvironment.selected(game)
    val draft = listOf(game.id, game.startupInstance, saved, game.startupEntry, game.startupSource,
        game.startupMemory, game.auxiliaryDrive)
    var system by rememberSaveable(draft) { mutableStateOf(saved) }
    var memory by rememberSaveable(draft) { mutableStateOf(if (memoryDrivers) game.startupMemory else "none") }
    var auxiliary by rememberSaveable(draft) { mutableStateOf(game.auxiliaryDrive) }
    var source by rememberSaveable(draft) { mutableStateOf(game.startupSource) }
    var command by rememberSaveable(draft) { mutableStateOf(if (game.startupSource.isEmpty()) "" else game.startupEntry) }
    val install = system == "install"
    val installed = system == "installed"
    val choices = when {
        installed -> targets
        install -> floppies
        else -> sources
    }
    val chosen = choices.firstOrNull { it.file.name == source }
    val validSource = system == "existing" || source.isEmpty() || chosen != null
    val canAddDrive = sources.size == 1 && GameLibrary.hardDisk(sources.single()) &&
        (system == "auto" || system == "freedos") && memory == "none"
    SettingChoice("系统盘 / 启动环境", BootEnvironment.label(system), systems.map(BootEnvironment::label), enabled) {
        val next = systems[it]
        if (system != next) {
            source = ""
            command = ""
            auxiliary = "auto"
        }
        system = next
        if (system != "auto" && system != "dos62") memory = "none"
    }
    if (system != "existing") {
        if (memoryDrivers && (system == "auto" || system == "dos62")) {
            val labels = BootEnvironment.MEMORY_LABELS.toList()
            SettingChoice("DOS 内存驱动", labels[BootEnvironment.MEMORIES.indexOf(memory).coerceAtLeast(0)], labels, enabled) {
                memory = BootEnvironment.MEMORIES[it]
            }
            Text("XMS / EMS 使用 DOS 6.2 驱动，扩展内存沿用系统设置。", style = MaterialTheme.typography.bodySmall)
        }
        if (canAddDrive) {
            val modes = listOf("auto","on","off")
            val labels = listOf("自动判断","提供可读 B 盘","关闭")
            SettingChoice("辅助分区", labels[modes.indexOf(auxiliary).coerceAtLeast(0)], labels, enabled) {
                auxiliary = modes[it]
            }
            Text("片头后黑屏可试用可读 B 盘。新方案使用独立副本，后续盘符会变化。切换后请重新启动，旧存档沿用原盘。", style = MaterialTheme.typography.bodySmall)
        }
        if (install) {
            Text("将新建独立的 FreeDOS(98) 硬盘。重新启动后，选择 A: 硬盘作为安装目标，第一软驱为 B:，按游戏提示换盘。", style = MaterialTheme.typography.bodySmall)
            Text("完成后正常退出，在此选择“启动已安装程序”。每次重新准备安装都会创建新硬盘。", style = MaterialTheme.typography.bodySmall)
        } else if (installed) {
            Text("选择安装完成的硬盘，填写盘内启动路径。留空时尝试识别唯一入口。程序会复制出独立游戏硬盘，保留安装目标。", style = MaterialTheme.typography.bodySmall)
        }
        val automatic = if (installed) "最近的安装目标" else "自动选择"
        val title = when {
            installed -> "安装目标硬盘"
            install -> "安装盘"
            else -> "游戏数据盘"
        }
        SettingChoice(title, chosen?.name ?: if (validSource) automatic else "请重新选择",
            listOf(automatic) + choices.map { it.name }, enabled) {
            val file = if (it == 0) "" else choices[it-1].file.name
            if (file != source) command = ""
            source = file
        }
        if (installed || install || source.isNotEmpty()) OutlinedTextField(command, onValueChange = { command = it },
            label = { Text(when {
                install -> "安装程序 · 例如 INSTALL.EXE"
                installed -> "游戏入口 · 例如 GAME/GAME.EXE"
                else -> "启动文件 · 留空自动选择，可填 DRESS/DRESS.BAT"
            }) }, singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth())
    }
    OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = {
        activity.prepareStartup(game, system, memory, source, command.trim(), if (canAddDrive) auxiliary else "auto", defaults)
    }, enabled = system in systems && validSource && enabled, modifier = Modifier.fillMaxWidth()) {
        Text(when {
            system == "existing" -> "使用现有盘位"
            install -> "准备新的安装硬盘"
            installed -> "建立可启动的游戏副本"
            else -> "准备系统盘 / 游戏硬盘"
        })
    }
}

@Composable
internal fun SettingChoice(title: String, selected: String, choices: List<String>, enabled: Boolean = true, change: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(shape = RoundedCornerShape(12.dp), onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(selected) }
            DropdownMenu(expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 340.dp)) {
                choices.forEachIndexed { index, value -> DropdownMenuItem(text = { Text(value) }, onClick = { change(index); expanded = false }) }
            }
        }
    }
}
