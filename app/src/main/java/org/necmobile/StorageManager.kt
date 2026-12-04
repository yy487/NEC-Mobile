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
    val picked=remember(completed,section){mutableStateMapOf<String,AppStorage.Entry>()}
    val eligible=remember(usage){usage?.rows.orEmpty().filter{it.selectable()}.associateBy{it.key()}}
    val selected=picked.values.filter{old->eligible[old.key()]?.let{it.bytes==old.bytes && it.modified==old.modified}==true}
    var confirm by remember(completed,section,owner){mutableStateOf<Boolean?>(null)}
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
    val choices=remember(visible){visible.filter { it.selectable() }}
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
                if(!inWindow || section.isNotEmpty()) Text(if(owner.isNotEmpty())ownerName else section.ifEmpty{"存储清理"},style=MaterialTheme.typography.titleLarge)
                if(section.isNotEmpty()) Text("当前占用  "+size(visible.sumOf{it.bytes}),color=LibraryMuted,style=MaterialTheme.typography.bodySmall)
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
                        val can=row.selectable()
                        val on=row.key() in picked
                        val toggle={if(on)picked.remove(row.key()) else picked[row.key()]=row;Unit}
                        Row(Modifier.fillMaxWidth().then(if(can)Modifier.toggleable(value=on,enabled=!busy,role=Role.Checkbox,onValueChange={toggle()}) else Modifier)
                            .padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
                            if(can) Checkbox(on,null) else LibraryIcon(LibrarySymbol.Chip,tint=LibraryMuted)
                            Column(Modifier.weight(1f)){
                                Text(row.name)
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
            if(section==AppStorage.STATES) OutlinedButton(onClick={confirm=true},enabled=!busy){Text("压缩")}
            Button(onClick={confirm=false},enabled=!busy){Text("清理 "+selected.size+" 项 · "+size(selected.sumOf{it.bytes}))}
        }
    }
    if(fullResult) AlertDialog(onDismissRequest={fullResult=false},title={Text("处理结果")},text={
        androidx.compose.foundation.text.selection.SelectionContainer{
            LazyColumn{item{Text(message)}}
        }
    },confirmButton={TextButton(onClick={fullResult=false}){Text("关闭")}})
    confirm?.let { compress ->
        val auto=selected.any{it.action==AppStorage.Action.SLOT && it.slot==StateSlots.AUTO}
        AlertDialog(onDismissRequest={confirm=null},title={Text(if(compress)"压缩所选存档？" else "清理所选项目？")},
            text={Text("已选 "+selected.size+" 项，占用 "+size(selected.sumOf{it.bytes})+"。"+
                    (if(compress)"完成后显示实际节省的空间。" else if(selected.any{it.action==AppStorage.Action.DISK})"其他游戏仍在使用的磁盘会保留。" else "完成后显示实际释放量。")+
                    (if(auto&&!compress)"删除上次会话后，此进度不能再继续。" else ""))},
            confirmButton={TextButton(onClick={val items=selected.toList();confirm=null;activity.applyStorage(items,compress)}){Text(if(compress)"压缩" else "确认清理")}},
            dismissButton={TextButton(onClick={confirm=null}){Text("取消")}})
    }
}
@Composable private fun StorageLink(title:String, detail:String, open:()->Unit){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(LibrarySurface).clickable(onClick=open).padding(15.dp),
        horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
        Text(title,Modifier.weight(1f));Text(detail,color=LibraryMuted);LibraryIcon(LibrarySymbol.Next,Modifier.size(16.dp),LibraryMuted)
    }
}
