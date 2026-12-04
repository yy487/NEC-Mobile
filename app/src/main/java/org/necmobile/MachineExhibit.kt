package org.necmobile

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private val components=listOf("整机","电源","软驱 A","软驱 B","显示输出","键盘")
@Composable internal fun MachineExhibit(initial:Int,close:()->Unit){
    var model by rememberSaveable {mutableIntStateOf(initial)}
    var part by rememberSaveable(model){mutableIntStateOf(0)}
    var monitor by rememberSaveable{mutableStateOf(true)}
    val context=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    var feedback by remember(model){mutableStateOf("")}
    val onPick by rememberUpdatedState<(Int,String)->Unit>{hit,message->part=hit;feedback=message}
    val display=remember(context){ ExhibitModelView(context){hit,message->onPick(hit,message)} }
    DisposableEffect(lifecycle,display){
        val observer=LifecycleEventObserver{_,event->
            if(event==Lifecycle.Event.ON_PAUSE) display.onPause()
            if(event==Lifecycle.Event.ON_RESUME) display.onResume()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer);display.onPause() }
    }
    LaunchedEffect(model,part,monitor){display.configure(model,part,monitor)}
    val machine=if(model==98)"PC-9801VM2" else "PC-8801mkIISR"
    val info=when(part){
        0->if(model==98)"1985 年的 VM2 使用 NEC V30 处理器，机身装有两台 5 英寸软驱。" else "1985 年的 Model 30 配备两台 5.25 英寸软驱。SR 系列带来 V2 显示模式与 YM2203 FM 音源。"
        1->"点机身上的开关给展品通电或断电，观察指示灯与屏幕。真实电脑断电会丢失内存中的运行状态。"
        2->"第一台软驱通常插入启动盘。游戏要求换盘时，在运行菜单中选择软驱 A，即可换入另一张镜像。"
        3->"第二台软驱可同时装入数据盘。"+(if(model==88)"一个 D88 文件还能封装多张内嵌盘，在 A、B 两个盘位分别选择盘号。" else "多盘游戏可以让 A 保留启动盘，按游戏提示在 B 更换数据盘。")
        4->"点屏幕调节 CRT 亮度。转到机身背面，点显示接口可断开或接通信号。展厅使用示意外设和演示画面。"
        else->"分体键盘用来输入命令、确认选项。部分游戏用数字小键盘 2、4、6、8 控制方向，手机上的滑动按键可以模拟这组键。"
    }
    Box(Modifier.fillMaxSize().background(LibraryBackground).systemBarsPadding()){
        BoxWithConstraints(Modifier.fillMaxSize().padding(top=48.dp)){
            val wide=maxWidth>maxHeight*1.35f
            val viewport:@Composable (Modifier)->Unit={mod->
                Box(mod.background(Color(0xff1a2527))){
                    AndroidView(factory={display},modifier=Modifier.fillMaxSize())
                }
            }
            val details:@Composable (Modifier)->Unit={mod->
                Column(mod.background(LibraryBackground).verticalScroll(rememberScrollState()).padding(horizontal=16.dp,vertical=10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        listOf(98,88).forEach{p->FilterChip(model==p,{if(model!=p){model=p;part=0}},{Text("PC-$p")})}
                    }
                    Text(machine+(if(model==88)" · Model 30" else ""),fontFamily=FontFamily.Monospace,fontWeight=FontWeight.Bold,color=LibraryText)
                    Text("单指旋转 · 双指缩放 · 点机身操作",style=MaterialTheme.typography.bodySmall,color=LibraryMuted)
                    if(feedback.isNotEmpty()) Text(feedback,color=LibraryAccent,style=MaterialTheme.typography.titleMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)){
                        components.forEachIndexed{i,label->FilterChip(part==i,{part=i;feedback="";
                            if(i==MuseumMesh.KEYS && !monitor)monitor=true
                            if(i==0)display.home() else display.facePart(i)
                        },{Text(label)})}
                    }
                    Text(info,style=MaterialTheme.typography.bodyMedium,color=LibraryText)
                    TextButton(onClick={
                        val url=if(model==98)"https://www.pc-9800.net/db_98/data/pc-9801vm.htm" else "https://archive.org/details/pc-8801mk-iisr-user-s-guide/page/n14/mode/1up"
                        val intent=Intent(Intent.ACTION_VIEW,Uri.parse(url))
                        try {context.startActivity(intent)} catch(_:android.content.ActivityNotFoundException){android.widget.Toast.makeText(context,"找不到浏览器",android.widget.Toast.LENGTH_SHORT).show()}
                    }){Text("机型资料 ↗")}
                }
            }
            if(wide) Row(Modifier.fillMaxSize()){viewport(Modifier.weight(1.45f).fillMaxHeight());details(Modifier.weight(1f).fillMaxHeight())}
            else Column(Modifier.fillMaxSize()){viewport(Modifier.weight(1.25f).fillMaxWidth());details(Modifier.weight(1f).fillMaxWidth())}
        }
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(48.dp).background(LibrarySurface).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=close){Text("‹ 返回",color=LibraryAccent)}
            Text("实机展厅",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,color=LibraryText)
            TextButton(onClick={monitor=!monitor}){Text(if(monitor)"仅看主机" else "显示整套",color=LibraryAccent)}
            TextButton(onClick={display.home()}){Text("复位视角",color=LibraryAccent)}
        }
    }
}
