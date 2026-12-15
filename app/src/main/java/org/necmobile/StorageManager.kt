package org.necmobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import org.necmobile.AppStorage.Mode

private val sections=listOf(AppStorage.REMAINS,AppStorage.DISKS,AppStorage.STATES,AppStorage.RESOURCES,AppStorage.CACHE,AppStorage.OTHER)
private val bands=listOf(Color(0xffc79068),Color(0xff81a784),Color(0xff719ab0),Color(0xff968ab6),Color(0xff859c95),Color(0xff877f75))

@Composable internal fun StorageManager(activity: MainActivity, usage: AppStorage.Usage?, message: String, completed: Int, inWindow:Boolean, modifier: Modifier) {
    LifecycleStartEffect(key1=activity){
        activity.storageVisible(true)
        onStopOrDispose{activity.storageVisible(false)}
    }
    val busy=activity.isWorking()
    fun size(bytes: Long)=android.text.format.Formatter.formatFileSize(activity,bytes)
    var section by rememberSaveable { mutableStateOf("") }
    var owner by rememberSaveable { mutableStateOf("") }
    var ownerName by rememberSaveable { mutableStateOf("") }
    var diskMode by remember(section){ mutableStateOf(Mode.PACK) }
    val mode=if(section==AppStorage.DISKS) diskMode else Mode.DELETE
    val picked=remember(completed,section,owner,mode){mutableStateMapOf<String,AppStorage.Entry>()}
    var importLevel by remember {mutableIntStateOf(MediaInput.level(activity))}
    val eligible=remember(usage,mode){usage?.rows.orEmpty().filter{it.supports(mode)}.associateBy{it.key()}}
    val selected=picked.values.filter{old->eligible[old.key()]?.let{it.bytes==old.bytes && it.modified==old.modified}==true}
    var confirm by remember(completed,section,owner,mode){mutableStateOf<Mode?>(null)}
    var fullResult by remember(message){mutableStateOf(false)}
    LaunchedEffect(usage){
        val obsolete=picked.keys-selected.map{it.key()}.toSet()
        if(obsolete.isNotEmpty()){obsolete.forEach(picked::remove);confirm=null}
    }
    val grouped=remember(usage){usage?.rows.orEmpty().groupBy { it.category }}
    val totals=remember(grouped){grouped.mapValues{(_,rows)->rows.sumOf{it.bytes}}}
    val owners=remember(grouped,section){grouped[section].orEmpty().groupBy{it.ownerId}.entries.sortedByDescending{e->e.value.sumOf{it.bytes}}}
    val rows=remember(owners,owner){owners.firstOrNull{it.key==owner}?.value.orEmpty().sortedByDescending{it.bytes}}
    val visible=if(owner.isEmpty()) grouped[section].orEmpty() else rows
    val choices=remember(visible,mode){visible.filter { it.supports(mode) }}
    fun label(action:Mode)=when(action){Mode.PACK->"压缩整理";Mode.RESTORE->"还原镜像";Mode.DELETE->"清理"}
    val total=totals.values.sum()
    val reclaim=(grouped[AppStorage.REMAINS].orEmpty()+grouped[AppStorage.CACHE].orEmpty()).filter{it.selectable()}.sumOf{it.bytes}
    val largest=remember(usage){usage?.rows.orEmpty().filter{it.gameId.isNotEmpty()}.groupBy{it.ownerId}.values
        .map{it.first().owner to it.sumOf{row->row.bytes}}.maxByOrNull{it.second}}
    fun back(){ if(owner.isNotEmpty()) owner="" else section="" }
    BackHandler(section.isNotEmpty()&&!busy){back()}
    Column(modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(18.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
            item {
                if(section.isNotEmpty()) TextButton(onClick={back()}){Text("‹ "+if(owner.isEmpty()) "存储清理" else section)}
                if(section.isNotEmpty()) Text(ownerName.ifEmpty{section},style=MaterialTheme.typography.titleLarge)
                if(section.isNotEmpty()) Text("当前占用  "+size(visible.sumOf{it.bytes}),color=LibraryMuted,style=MaterialTheme.typography.bodySmall)
                if(section==AppStorage.DISKS) {
                    val disks=visible.filter{it.action==AppStorage.Action.DISK && it.logical>0}
                    val saved=disks.sumOf{it.logical-it.bytes}
                    Text("原盘容量 "+size(disks.sumOf{it.logical})+" · 已节省 "+size(saved.coerceAtLeast(0)),color=LibraryAccent)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        Mode.values().forEach{action->
                            FilterChip(selected=mode==action,enabled=!busy,onClick={diskMode=action},label={Text(label(action))})
                        }
                    }
                    Text(when(mode){
                        Mode.PACK->"深度压缩并合并游戏写入。只保留更小的文件。"
                        Mode.RESTORE->"恢复为普通可写磁盘，保留游戏进度。"
                        Mode.DELETE->"只可删除未被启动配置或存档引用的磁盘。"
                    },color=LibraryMuted,style=MaterialTheme.typography.bodySmall)
                }
            }
            if(usage==null){
                item{Text(if(message.isEmpty())"正在读取应用用量…" else "用量暂不可用",color=LibraryMuted)}
                if(message.isNotEmpty()) item{TextButton(onClick=activity::retryStorage){Text("重新读取用量")}}
            } else if(section.isEmpty()){
                item {
                    Text("应用数据  "+size(total),style=MaterialTheme.typography.titleMedium)
                    Text("设备可用  "+size(usage.available),color=LibraryMuted)
                    Text("残留与可清缓存  "+size(reclaim),color=LibraryAccent)
                    largest?.let{Text("占用最多  "+it.first+" · "+size(it.second),color=LibraryMuted,style=MaterialTheme.typography.bodySmall)}
                    Row(Modifier.fillMaxWidth().padding(vertical=12.dp).height(8.dp).clip(RoundedCornerShape(4.dp))){
                        sections.forEachIndexed{i,c->val n=totals[c]?:0L;if(n>0) Spacer(Modifier.weight(n.toFloat()/total).fillMaxHeight().background(bands[i]))}
                    }
                }
                items(sections){c->
                    StorageLink(c,size(totals[c]?:0L)){section=c}
                }
                item {
                    Text("导入磁盘压缩",style=MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                        listOf(MediaInput.RAW to "关闭",MediaInput.NORMAL to "标准",MediaInput.DEEP to "高压").forEach{(level,name)->
                            FilterChip(selected=importLevel==level,enabled=!busy,onClick={
                                activity.getSharedPreferences("storage",0).edit().putInt("diskLevel",level).apply()
                                importLevel=level
                            },label={Text(name)})
                        }
                    }
                    Text("只影响新导入、还原备份和新建的游戏盘。高压耗时较长，已有磁盘可进入“游戏磁盘”单独整理。",color=LibraryMuted,style=MaterialTheme.typography.bodySmall)
                }
                item{Text("统计应用内副本。手机“下载”里的原盘仍单独占用空间。",color=LibraryMuted,style=MaterialTheme.typography.bodySmall)}
            } else {
                if(choices.isNotEmpty()) item {
                    val all=choices.all{it.key() in picked}
                    TextButton(enabled=!busy,onClick={if(all)choices.forEach{picked.remove(it.key())} else choices.forEach{picked[it.key()]=it}}){
                        Text(if(all)"取消全选" else "选择全部可操作项（"+choices.size+"）")
                    }
                }
                if(owner.isEmpty()) items(owners,key={it.key}){group->
                    val first=group.value.first()
                    val duplicate=owners.count{it.value.first().owner==first.owner}>1
                    StorageLink(first.owner+(if(duplicate)" · "+first.gameId.take(6) else ""),size(group.value.sumOf{it.bytes})){ownerName=first.owner;owner=group.key}
                } else {
                    rows.firstOrNull()?.takeIf{it.gameId.isNotEmpty()}?.let { game ->
                        item{TextButton(enabled=!busy,onClick={activity.manageStorageGame(game.platform,game.gameId)}){Text("打开游戏管理")}}
                    }
                    items(rows,key={it.key()}){row->
                        val can=row.supports(mode)
                        val on=row.key() in picked
                        val toggle={if(on)picked.remove(row.key()) else picked[row.key()]=row;Unit}
                        Row(Modifier.fillMaxWidth().then(if(can)Modifier.toggleable(value=on,enabled=!busy,role=Role.Checkbox,onValueChange={toggle()}) else Modifier)
                            .padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                            if(can) Checkbox(on,null) else LibraryIcon(LibrarySymbol.Chip,tint=LibraryMuted)
                            Column(Modifier.weight(1f)){
                                Text(row.name)
                                if(row.action==AppStorage.Action.DISK && row.bytes>0)
                                    Text(if(row.logical<0)"磁盘无法读取" else if(row.packed)"已压缩 · 原盘 "+size(row.logical) else "普通镜像",color=LibraryAccent,style=MaterialTheme.typography.bodySmall)
                                if(row.reason.isNotEmpty()) Text(row.reason,color=LibraryMuted,style=MaterialTheme.typography.bodySmall)
                            }
                            Text(size(row.bytes),color=LibraryMuted)
                        }
                        HorizontalDivider(color=LibraryLine)
                    }
                }
                if(visible.isEmpty()) item{Text("此处暂无文件",color=LibraryMuted)}
            }
        }
        if(busy || message.isNotEmpty()) Column(Modifier.fillMaxWidth().background(LibrarySurface).padding(horizontal=14.dp,vertical=6.dp)){
            if(busy){LinearProgressIndicator(Modifier.fillMaxWidth());Text(activity.progressText(),style=MaterialTheme.typography.bodySmall)}
            else Row(verticalAlignment=Alignment.CenterVertically){
                Text(message,Modifier.weight(1f),color=LibraryAccent,style=MaterialTheme.typography.bodyMedium,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if(message.length>45)TextButton(onClick={fullResult=true}){Text("详情")}
            }
        }
        if(selected.isNotEmpty()) Row(Modifier.fillMaxWidth().background(LibrarySurface).padding(10.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            if(section==AppStorage.STATES) OutlinedButton(onClick={confirm=Mode.PACK},enabled=!busy){Text("压缩")}
            Button(onClick={confirm=mode},enabled=!busy){Text(label(mode)+" "+selected.size+" 项 · "+size(selected.sumOf{it.bytes}))}
        }
    }
    if(fullResult) AlertDialog(onDismissRequest={fullResult=false},title={Text("处理结果")},text={
        androidx.compose.foundation.text.selection.SelectionContainer{
            LazyColumn{item{Text(message)}}
        }
    },confirmButton={TextButton(onClick={fullResult=false}){Text("关闭")}})
    confirm?.let { action ->
        val auto=selected.any{it.action==AppStorage.Action.SLOT && it.slot==StateSlots.AUTO}
        AlertDialog(onDismissRequest={confirm=null},title={Text(label(action)+"所选项目？")},
            text={Text("已选 "+selected.size+" 项，占用 "+size(selected.sumOf{it.bytes})+"。"+
                    (when(action){
                        Mode.PACK->"完成后显示节省的空间。"
                        Mode.RESTORE->"还原后逻辑容量 "+size(selected.sumOf{it.logical})+"，请预留空间。"
                        Mode.DELETE->if(selected.any{it.action==AppStorage.Action.DISK})"将删除所选磁盘，其他游戏仍在使用的磁盘会保留。" else "完成后显示实际释放量。"
                    })+(if(auto&&action==Mode.DELETE)"删除上次会话后，此进度不能再继续。" else ""))},
            confirmButton={TextButton(onClick={val items=selected.toList();confirm=null;activity.applyStorage(items,action)}){Text("确认"+label(action))}},
            dismissButton={TextButton(onClick={confirm=null}){Text("取消")}})
    }
}
@Composable private fun StorageLink(title:String, detail:String, open:()->Unit){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(LibrarySurface).clickable(onClick=open).padding(15.dp),
        horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
        Text(title,Modifier.weight(1f));Text(detail,color=LibraryMuted);LibraryIcon(LibrarySymbol.Next,Modifier.size(16.dp),LibraryMuted)
    }
}
