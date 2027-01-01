package org.necmobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keep route names compatible with the optional desktop shell. */
internal enum class LibraryPage(val route:String,val title:String,val symbol:LibrarySymbol,val parent:String?=null) {
    Games("library","游戏库",LibrarySymbol.Library),
    Recent("progress","进度",LibrarySymbol.Play),
    Manage("manage","管理",LibrarySymbol.Folder),
    Settings("settings","设置",LibrarySymbol.Settings),
    Storage("storage","存储清理",LibrarySymbol.Hard,"manage"),
    Updates("updates","最近更新",LibrarySymbol.Book,"settings");

    companion object {
        fun from(route:String)=entries.firstOrNull { it.route==route } ?: Games
    }
}

internal enum class GamePanel(val label:String) {
    Overview("概览"), Media("磁盘"), Options("配置"), Files("资料")
}

@Composable internal fun LibraryBar(current:LibraryPage, enabled:Boolean, pending:Int, updateAvailable:Boolean, navigate:(String)->Unit) {
    Column(Modifier.background(Color(0xff1c231f)).navigationBarsPadding()) {
        HorizontalDivider(color=LibraryLine)
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=4.dp)) {
            LibraryPage.entries.filter { it.parent==null }.forEach { tab ->
                val selected=(current.parent ?: current.route)==tab.route
                val color=if(selected)LibraryAccent else LibraryMuted
                Column(Modifier.weight(1f).heightIn(min=56.dp).clip(RoundedCornerShape(12.dp))
                    .selectable(selected,enabled=enabled,role=Role.Tab,onClick={navigate(tab.route)}),
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    Box(Modifier.size(56.dp,27.dp).background(if(selected)Color(0xff344635) else Color.Transparent,
                        RoundedCornerShape(14.dp)),contentAlignment=Alignment.Center) {
                        LibraryIcon(tab.symbol,tint=color)
                        if((tab==LibraryPage.Manage && pending>0) || (tab==LibraryPage.Settings && updateAvailable)) Box(Modifier.align(Alignment.TopEnd)
                            .padding(end=6.dp).size(7.dp).background(Color(0xffffce7c),RoundedCornerShape(4.dp)))
                    }
                    Text(tab.title,fontSize=13.sp,color=if(selected)LibraryText else LibraryMuted)
                }
            }
        }
    }
}

@Composable internal fun GamePanelBar(current:GamePanel, enabled:Boolean, select:(GamePanel)->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp)) {
        for(tab in GamePanel.entries) {
            val selected=current==tab
            Column(Modifier.weight(1f).selectable(selected,enabled=enabled,role=Role.Tab,onClick={select(tab)}),
                horizontalAlignment=Alignment.CenterHorizontally) {
                Text(tab.label,Modifier.padding(vertical=11.dp),color=if(selected) LibraryAccent else LibraryMuted,
                    fontWeight=if(selected)FontWeight.Bold else FontWeight.Normal)
                Box(Modifier.fillMaxWidth(.65f).height(3.dp).background(if(selected) LibraryAccent else Color.Transparent))
            }
        }
    }
    HorizontalDivider(color=LibraryLine)
}

/** Only visible rows load a thumbnail. Existing sessions without one remain playable. */
@Composable internal fun SessionPreview(slots:StateSlots, slot:Int, revision:Int, fallback:@Composable ()->Unit) {
    val bitmap by produceState<android.graphics.Bitmap?>(null,slots,slot,revision) {
        value=withContext(Dispatchers.IO) { slots.thumbnail(slot) }
    }
    val image=bitmap
    Box(Modifier.width(104.dp).aspectRatio(1.6f).clip(RoundedCornerShape(8.dp)).background(Color.Black),
        contentAlignment=Alignment.Center) {
        if(image==null) fallback() else Image(image.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
    }
}

@Composable internal fun SavedGames(activity:MainActivity, game:GameLibrary.Game, revision:Int) {
    val slots=remember(game.id){activity.slotsFor(game)}
    val saved by produceState<List<Pair<Int,String>>?>(null,game.id,revision) {
        value=withContext(Dispatchers.IO) {
            (listOf(StateSlots.AUTO,StateSlots.QUICK)+(1..StateSlots.COUNT)).mapNotNull { slot ->
                if(runCatching { slots.folder(slot) }.getOrNull()!=null) slot to slots.label(slot) else null
            }
        }
    }
    val data=saved
    if(data==null || data.isEmpty()) {
        Text(if(data==null)"正在读取进度…" else "尚无即时档，游戏内可随时快存。",Modifier.padding(16.dp),
            color=LibraryMuted,style=MaterialTheme.typography.bodySmall)
    } else {
        data.forEachIndexed { index,(slot,label) ->
            if(index>0) HorizontalDivider(color=LibraryLine)
            Row(Modifier.fillMaxWidth().clickable(enabled=!activity.isWorking()){activity.loadFromLibrary(game,slot)}
                .padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                SessionPreview(slots,slot,revision){LibraryIcon(LibrarySymbol.Floppy,tint=LibraryMuted)}
                Text(label,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,maxLines=4,overflow=TextOverflow.Ellipsis)
                LibraryIcon(LibrarySymbol.Play,tint=LibraryAccent)
            }
        }
    }
}
