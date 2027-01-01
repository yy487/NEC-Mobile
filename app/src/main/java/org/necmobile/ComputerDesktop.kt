package org.necmobile

import androidx.compose.foundation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

internal val DeskPaper=Color(0xfff2efdf)
internal val DeskPage=Color(0xfffaf7e9)
internal val DeskInk=Color(0xff262c42)
internal val DeskBlue=Color(0xff354c80)
private val edge=Color(0xff8d938e)
private val mono=FontFamily.Monospace
private val labels=listOf("游戏库","最近更新","存储清理","设置")
private val tabs=listOf("library","updates","storage","settings")
private val tabSymbols=listOf(LibrarySymbol.Library,LibrarySymbol.Book,LibrarySymbol.Folder,LibrarySymbol.Settings)

@Composable internal fun ComputerDesktop(
    platform:Int, games:List<GameLibrary.Game>, platformChange:(Int)->Unit, add:()->Unit,
    start:(GameLibrary.Game)->Unit, hasSession:(String)->Boolean, manage:(GameLibrary.Game)->Unit, museum:()->Unit,
    trackpad:Boolean, togglePad:()->Unit, tab:String, panelKey:String, windowTitle:String?,
    busy:Boolean, windowState:androidx.compose.runtime.saveable.SaveableStateHolder, updateAvailable:Boolean,
    closeWindow:()->Unit, navigate:(String)->Unit, panel:@Composable ()->Unit
){
    val atlas=ImageBitmap.imageResource(R.drawable.desk_sprites)
    var selection by rememberSaveable(platform){mutableStateOf("")}
    var page by rememberSaveable(platform){mutableIntStateOf(0)}
    var open by rememberSaveable(platform){mutableStateOf(true)}
    val catalog=windowTitle==null
    val reveal=remember{androidx.compose.animation.core.Animatable(1f)}
    LaunchedEffect(panelKey){reveal.snapTo(.78f);reveal.animateTo(1f,tween(125))}
    val selected=games.firstOrNull{it.id==selection}
    val ordered=remember(games){
        val names=java.text.Collator.getInstance()
        games.sortedWith(compareBy<GameLibrary.Game,String>(names){it.name}.thenBy{it.id})
    }
    Column(Modifier.fillMaxSize().background(DeskInk).systemBarsPadding()){
        Row(Modifier.fillMaxWidth().height(42.dp).background(DeskPaper).padding(horizontal=9.dp),verticalAlignment=Alignment.CenterVertically){
            Sprite(atlas,6,Modifier.size(27.dp))
            Text("NEC Mobile",Modifier.padding(horizontal=7.dp),fontFamily=mono,fontWeight=FontWeight.Bold,color=DeskInk,fontSize=14.sp)
            var files by remember{mutableStateOf(false)}
            Box{
                DeskButton("文件 ▾"){if(!busy)files=true}
                DropdownMenu(files,{files=false}){
                    DropdownMenuItem(text={Text("游戏目录")},onClick={files=false;open=true;navigate("library")})
                    DropdownMenuItem(text={Text("导入磁盘")},onClick={files=false;add()})
                    DropdownMenuItem(text={Text("实机展厅")},onClick={files=false;museum()})
                }
            }
            Spacer(Modifier.weight(1f))
            var platforms by remember{mutableStateOf(false)}
            Box{
                DeskButton("PC-$platform ▾"){if(!busy)platforms=true}
                DropdownMenu(platforms,{platforms=false}){
                    listOf(98,88).forEach{p->DropdownMenuItem(text={Text("PC-$p")},onClick={platforms=false;platformChange(p)})}
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()){
            Image(painterResource(R.drawable.desktop_coast),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop,alignment=Alignment.BottomEnd)
            val wide=maxWidth>maxHeight*1.2f
            val rail=if(wide)86.dp else 0.dp
            val margin=if(wide)10.dp else 12.dp
            val availableW=(maxWidth-rail-margin*2).coerceAtLeast(100.dp)
            val cols=(availableW/88.dp).toInt().coerceIn(2,9)
            val availableH=(maxHeight-margin*2).coerceAtLeast(90.dp)
            val header=32.dp;val footer=44.dp
            val rowHeight=if(wide)78.dp else 90.dp
            val budget=if(wide) availableH else (availableH-70.dp).coerceAtLeast(120.dp)
            val maxRows=((budget-header-footer)/rowHeight).toInt().coerceIn(1,8)
            val lines=((games.size+cols-1)/cols).coerceIn(1,maxRows)
            val capacity=lines*cols
            val pageCount=maxOf(1,(games.size+capacity-1)/capacity)
            val sheetHeight by animateDpAsState(
                if(catalog)(header+footer+rowHeight*lines).coerceAtMost(availableH) else budget.coerceAtMost(availableH),
                animationSpec=tween(160),label="窗口高度")
            val current=page.coerceIn(0,pageCount-1)
            val visible=ordered.drop(current*capacity).take(capacity)
            LaunchedEffect(capacity){
                val index=ordered.indexOfFirst{it.id==selection}
                if(index>=0)page=index/capacity
            }
            val showFolder={open=true;navigate("library")}
            val utilities:@Composable ()->Unit={
                if(!open && catalog) DesktopShortcut(atlas,7,"游戏目录",showFolder)
                DesktopShortcut(atlas,6,"实机展厅"){if(!busy)museum()}
                DesktopShortcut(atlas,7,"导入磁盘"){if(!busy)add()}
            }
            if(wide){
                Column(Modifier.align(Alignment.TopStart).width(rail).padding(top=6.dp),horizontalAlignment=Alignment.CenterHorizontally){utilities()}
            }else{
                Row(Modifier.align(if(open || !catalog) Alignment.BottomStart else Alignment.TopStart).padding(start=8.dp,bottom=4.dp),
                    horizontalArrangement=Arrangement.spacedBy(4.dp)){utilities()}
            }
            if(open || !catalog) Box(Modifier.padding(start=rail+margin,end=margin,top=margin).width(availableW).height(sheetHeight)){
                // The desktop and its menu stay in place as the focused window changes.
                Spacer(Modifier.offset(2.dp,3.dp).fillMaxSize().background(Color(0x77303248)))
                Column(Modifier.fillMaxSize().background(DeskPaper).border(1.dp,DeskInk).padding(1.dp)){
                    Row(Modifier.fillMaxWidth().height(header).background(DeskBlue).padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                        LibraryIcon(if(catalog) LibrarySymbol.Folder else tabSymbols[tabs.indexOf(tab).coerceAtLeast(0)],Modifier.size(17.dp),DeskPaper)
                        Text(windowTitle?:"游戏目录",Modifier.padding(start=7.dp),color=Color.White,fontSize=14.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Canvas(Modifier.weight(1f).height(12.dp).padding(horizontal=10.dp)){
                            for(i in 1..4) drawLine(Color(0xff8391b3),Offset(0f,size.height*i/5),Offset(size.width,size.height*i/5),1.dp.toPx())
                        }
                        if(catalog && pageCount>1){
                            WindowControl("上一页","‹",current>0){page=current-1}
                            Text("${current+1}/$pageCount",color=Color.White,fontFamily=mono,fontSize=11.sp)
                            WindowControl("下一页","›",current+1<pageCount){page=current+1}
                        }
                        if(catalog)WindowControl("收起游戏目录","−"){open=false}
                        else WindowControl("关闭"+windowTitle,"×",!busy,closeWindow)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().background(DeskPage).graphicsLayer{alpha=reveal.value}){
                        if(!catalog) windowState.SaveableStateProvider(panelKey){panel()}
                        else if(games.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                            DeskButton("＋ 导入第一款游戏",add)
                        } else {
                            Column(Modifier.fillMaxSize()){
                                repeat(lines){y->Row(Modifier.fillMaxWidth().weight(1f)){
                                    repeat(cols){x->
                                        val game=visible.getOrNull(y*cols+x)
                                        Box(Modifier.weight(1f).fillMaxHeight(),contentAlignment=Alignment.Center){
                                            if(game!=null){
                                                val chosen=selection==game.id
                                                Column(Modifier.fillMaxSize().combinedClickable(onDoubleClick={selection=game.id;start(game)},
                                                    onLongClick={selection=game.id;manage(game)},onClick={selection=game.id})
                                                    .semantics{this.selected=chosen}.padding(top=if(wide)3.dp else 6.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                                    Sprite(atlas,game.desktopIcon,Modifier.size(if(wide)39.dp else 45.dp))
                                                    Text(game.name,Modifier.padding(horizontal=2.dp).clip(RoundedCornerShape(2.dp))
                                                        .background(if(chosen)DeskBlue else Color.Transparent).padding(horizontal=4.dp,vertical=1.dp),
                                                        color=if(chosen)Color.White else DeskInk,fontSize=12.sp,lineHeight=14.sp,
                                                        textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                }}
                            }
                            if(trackpad) DesktopPointer(visible,cols,lines,{selection=it.id},{selection=it.id;start(it)})
                        }
                    }
                    if(catalog) HorizontalDivider(color=edge,thickness=1.dp)
                    if(catalog) Row(Modifier.fillMaxWidth().height(footer-1.dp).padding(horizontal=5.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f).padding(start=4.dp)){
                            Text(selected?.name?:"${games.size} 个项目",color=DeskInk,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=12.sp,lineHeight=15.sp)
                            if(selected!=null) Text("${selected.media.size} 个镜像",color=Color(0xff575e6c),fontSize=10.sp,lineHeight=12.sp)
                        }
                        if(selected!=null){ DeskButton("管理"){manage(selected)}; DeskButton(if(hasSession(selected.id))"继续" else "运行",prominent=true){start(selected)} }
                        DeskButton(if(trackpad)"触控板 ✓" else "触控板",togglePad)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(45.dp).background(DeskPaper),verticalAlignment=Alignment.CenterVertically){
            tabs.forEachIndexed{i,id->
                val active=id==tab
                Row(Modifier.weight(1f).fillMaxHeight().background(if(active)Color(0xffdfe3e6) else DeskPaper)
                    .semantics{this.selected=active;role=Role.Tab}
                    .clickable(enabled=!busy){if(id=="library")open=true;navigate(id)},
                    horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                    LibraryIcon(tabSymbols[i],Modifier.size(15.dp),if(active)DeskBlue else DeskInk)
                    Text(if(id=="updates" && updateAvailable)"有新版本" else labels[i],Modifier.padding(start=4.dp),color=if(active)DeskBlue else DeskInk,fontWeight=if(active)FontWeight.SemiBold else FontWeight.Normal,fontSize=12.sp,maxLines=1)
                }
            }
        }
    }
}

@Composable private fun DeskButton(label:String,action:()->Unit){DeskButton(label,false,action)}
@Composable private fun DeskButton(label:String,prominent:Boolean=false,action:()->Unit){
    Box(Modifier.fillMaxHeight().clickable(onClick=action).padding(horizontal=4.dp),contentAlignment=Alignment.Center){
        Text(label,Modifier.background(if(prominent)DeskBlue else Color.Transparent).padding(horizontal=5.dp,vertical=3.dp),
            color=if(prominent)Color.White else DeskInk,fontSize=12.sp,lineHeight=15.sp,fontWeight=if(prominent)FontWeight.Bold else FontWeight.Medium)
    }
}
@Composable private fun WindowControl(description:String,glyph:String,enabled:Boolean=true,action:()->Unit){
    Box(Modifier.width(32.dp).fillMaxHeight().clickable(enabled=enabled,onClick=action).semantics{contentDescription=description},contentAlignment=Alignment.Center){
        Text(glyph,Modifier.background(DeskPaper).padding(horizontal=5.dp),color=if(enabled)DeskInk else edge,fontFamily=mono,fontSize=13.sp,lineHeight=15.sp)
    }
}
@Composable private fun DesktopShortcut(atlas:ImageBitmap,index:Int,label:String,action:()->Unit){
    Column(Modifier.width(75.dp).height(65.dp).clickable(onClick=action),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally){
        Sprite(atlas,index,Modifier.size(36.dp))
        Text(label,Modifier.background(Color(0xa52a354e)).padding(horizontal=4.dp),color=Color.White,fontSize=11.sp,lineHeight=14.sp)
    }
}
@Composable private fun Sprite(atlas:ImageBitmap,index:Int,modifier:Modifier){
    Canvas(modifier){
        val cell=IntSize(atlas.width/4,atlas.height/2)
        drawImage(atlas,IntOffset(index%4*cell.width,index/4*cell.height),cell,
            dstSize=IntSize(size.width.roundToInt(),size.height.roundToInt()),filterQuality=FilterQuality.Low)
    }
}
@Composable private fun DesktopPointer(games:List<GameLibrary.Game>,cols:Int,rows:Int,select:(GameLibrary.Game)->Unit,launch:(GameLibrary.Game)->Unit){
    val choose by rememberUpdatedState(select);val play by rememberUpdatedState(launch)
    val view=LocalViewConfiguration.current
    var relative by remember{mutableStateOf(Offset(.40f,.48f))}
    Canvas(Modifier.fillMaxSize().pointerInput(games.map{it.id},cols,rows){
        var lastId="";var lastTime=0L
        awaitEachGesture{
            val down=awaitFirstDown();val mouse=down.type==PointerType.Mouse
            var position=if(mouse)down.position else Offset(relative.x*size.width,relative.y*size.height)
            var travel=0f
            do{
                val event=awaitPointerEvent()
                val change=event.changes.firstOrNull{it.id==down.id}?:break
                val delta=change.positionChange();travel+=delta.getDistance()
                position=if(mouse)change.position else position+delta*1.35f
                relative=Offset((position.x/size.width.coerceAtLeast(1)).coerceIn(0f,.99999f),(position.y/size.height.coerceAtLeast(1)).coerceIn(0f,.99999f))
                position=Offset(relative.x*size.width,relative.y*size.height);change.consume()
                if(!change.pressed){
                    if(travel<=view.touchSlop){
                        val index=(relative.y*rows).toInt()*cols+(relative.x*cols).toInt()
                        games.getOrNull(index)?.let{game->
                            choose(game)
                            if(game.id==lastId && change.uptimeMillis-lastTime<=view.doubleTapTimeoutMillis){lastId="";play(game)}
                            else{lastId=game.id;lastTime=change.uptimeMillis}
                        }
                    }else lastId=""
                    break
                }
            }while(true)
        }
    }){
        val point=Offset(relative.x*size.width,relative.y*size.height);val u=1.dp.toPx()
        val shape=Path().apply{moveTo(point.x,point.y);lineTo(point.x+4*u,point.y+18*u);lineTo(point.x+8*u,point.y+12*u);lineTo(point.x+15*u,point.y+10*u);close()}
        drawPath(shape,DeskInk,style=Stroke(3*u));drawPath(shape,Color.White)
    }
}
