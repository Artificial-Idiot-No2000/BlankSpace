package com.blankcanvas.spatial.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.battle.AppMode
import com.blankcanvas.spatial.ui.theme.*

private data class Topic(val title:String,val what:String,val how:String,val tip:String,val page:Int)
private val chapters = listOf(
    "入门" to listOf(
        Topic("认识房间","环顾墙面和地面，看到网格后点「快速进入」。","没有扫描权限时，可在空间页选练习房间。","缺角选继续补扫。玻璃缺面可选补窗面，标记窗框两个对角。",5),
        Topic("第一笔","手柄扣扳机。徒手先点「开启手势」并允许。","竖起拇指，伸直食指，其余三指收拢。","枪口对准画面，压下拇指开火，抬起停笔。双手可独立作画。",0),
        Topic("行走精扫","地面青圈是建议站位。先看清脚边，有空位再微调。","只有金环时，原地转头即可。用准星对准环心，稳住等它变绿。","至少采集 5 个视角。「本机重建」亮起后可随时选择。",5),
        Topic("原地深度精扫","不方便走动时，选择「原地深度精扫」。","看着一处边缘停稳，向一侧倾身后再停一秒。","点「本机重建」。完成后在空间页查看「扫描结果」。",5),
        if (com.blankcanvas.spatial.core.scan.ScanCapabilities.stereo)
            Topic("AI 双目","行走精扫和桌上物件都可手动开启 AI 双目。","靠近静物，停稳一秒。图像只在头显内存中处理。","采到双目图还需校验。查看「扫描结果」确认 AI 是否参与。",5)
        else
            Topic("系统深度","在支持的头显上，精扫使用系统深度，无需相机权限。","看着同一处侧移，停稳后再换个角度。","深度不可用时，点「切换快速扫描」继续。",5),
        Topic("电脑重建","行走精扫后可选电脑重建，需 USB 线和电脑工具。","等头显显示编号，接线，在电脑上双击「开始电脑重建」。","输入 8 位编号并回车。想退出等待，点「改用本机」。",5),
        Topic("局部精扫","进入画布后，到空间页选择「局部精扫」。","桌上物件从约半米处斜看，侧移取景，四周留出桌面。","墙面缺口选「修补墙面和家具」。从侧面核对青色预览再确认。",5),
        Topic("撤销与重做","底栏左弯箭头撤销，右弯箭头重做。","长按可连续回退，移出按钮就停止。","手柄轻按 A / X 撤销，B / Y 开关菜单。",6),
        Topic("腕上菜单和摇杆","抬起副手看快捷菜单，握住副手托起色盘。","按下主手摇杆，拨向工具后松手确认。","回到中间放开可取消。交互设置可切换主手。",5),
        Topic("底栏与物件菜单","点底栏左侧状态球，沿旋钮拖动调整笔尖。","选物件菜单，再点家具，可填色、取色或锁面。","再点状态球取消。底栏会随工具给出退出选项。",0),
        Topic("位置与专注模式","到交互与画质，选位置与专注模式。","试试调低底栏，改变距离和倾角，或把侧栏移到右边。","打开落笔时淡出底栏，停笔后操作栏会回来。",5),
        Topic("房间主题","在画笔页切到房间主题，比较三幅预览。","点选一种风格，准备完成后查看家具细节。","透视时自动隐藏摆件。动态和环境声可分别关闭。",0),
        Topic("透视与流畅度","从底栏或空间页切到透视，看清周围环境。","如果画面吃力，在交互与画质切到流畅。","空间不清楚时先停下，回到安全边界内。",5)
    ),
    "画笔" to listOf(
        Topic("空间色盘","点底栏「色盘」选色，移到盘外就能接着画。","拖标题移位，摇杆调角度和距离。调色页可调明暗。","找不到色盘时，到交互与画质把它移回面前。",4),
        Topic("擦掉笔迹","选橡皮，按住扳机拖过当前层笔迹。指枪压拇指，指尖或笔尖轻触拖动。",
            "点左下色球调大小。点「回到画笔」恢复原色和笔宽，擦错可撤销。",
            "握住手柄侧键可临时擦。想去掉物件底色，到调色页打开「擦底色」。",0),
        Topic("我的色板","在调色页打开我的色板，点空格保存当前色。","要覆盖旧色，先点存入，再选目标格。","12 个色位可长期保留，也可以更名或移除颜色。",4),
        Topic("贴面、空中与混合","贴面跟随墙和家具，空中在指定距离落笔。","混合会在靠近表面时自动贴合。","担心蹭到邻近物体，可以锁定首个表面。",1),
        Topic("图形与印章","在工具的常用页选直线、矩形或圆形。","按住确定起点，拖出轮廓，松手完成。","星章、爱心和雪花可点按，也能拖动改变大小。",1),
        Topic("圆弧与贝塞尔","选精绘里的圆弧或贝塞尔，设定弯曲幅度。","从起点拖向终点，观察预览，松手落笔。","滑块跨过中点会反向弯曲，居中可画直线。",1),
        Topic("方向吸附","先画一条直线，打开精绘，选平行或垂直。","再拖一条线，方向会参考上一条直线。","15° 按固定角度吸附，切到自由即可解除。",1),
        Topic("吸管和对称","用吸管点已有笔迹，采色后自动回到画笔。","选设对称轴，再点一下要作为中心的位置。","点关闭对称即可恢复单侧绘画。",1),
        Topic("材质与预设","试试霓虹管的亮芯、虹彩的变色和星尘的颗粒。","调好硬度、透明度和平滑，点存入再选位置。","也可以保存橡皮。点已存位置即可恢复预设。",2),
        Topic("双色渐变","先选起点色，到笔效页打开双色渐变。","点一个终点色，用滑块调整过渡距离。","拖出一笔看颜色变化，点关闭渐变恢复纯色。",2)
    ),
    "编辑" to listOf(
        Topic("给整件物体上色","调色页开启整块填色，先看高亮再点。","部件只填相连区域。整件可合并同一盏灯的灯罩和灯座。","「全部」会改变房间内同类物件，可撤销。",4),
        Topic("给图形内部填色","先画一个封闭圆，换色，选精绘里的局部填充。","点圆心附近，颜色会沿当前面的轮廓铺开。","不成功时检查缺口，边缘距落点应小于 96 厘米。",1),
        Topic("画层与底色","点名称切换画层，隐藏或锁定后不可落笔。","橡皮擦除当前层的笔迹，其余层不受影响。","整块填色属于房间底色，与笔迹分开保留。",3),
        Topic("管理画层","点管理图层，修改层名后确认更名。","用上移或下移调整顺序，向下合并可腾出一层。","进行合并前，确认两层都已显示、解锁。",3),
        Topic("框选与套索","在当前画层拖出矩形，或用套索围着笔迹画一圈。","点用当前色可重新上色，也可删除选中的部分。","切换画层会释放选区。误操作可撤销。",3),
        Topic("贴面移动与复制","选中笔迹后点移动或复制，按住扳机拖向目标。","观察半透明预览，松手把图案贴在新位置。","转角处放不下时，先缩小，或换一块更平整的墙。",3),
        Topic("双手调整","移动或复制时，主手拖动，副手按住握持键。","两手分开可放大，转动两手连线可旋转。","用鼠标时在画层页点缩放或每次转动 15°。",3)
    ),
    "画板" to listOf(
        Topic("架起画板","在纸张与背景选横向、正方形或竖向。","点右上角新画板，回到画室，直接在纸上画。","最多同时摆放三幅，顶部编号可切换当前画板。",9),
        Topic("纸张与背景","选白纸、透明或当前色，再试着画一笔。","需要底图时选图片，背景会与作品一起保存。","透明底的高清 PNG 只保留可见笔迹。",9),
        Topic("悬挂参考图","在参考图片里点悬挂参考图，选择本地图片。","参考图只读。要描摹，点切为可绘画背景。","没有系统选择器时，可读取 Import 文件夹最新图片。",9),
        Topic("摆放与转向","打开位置与方向，点拖动摆放，按扳机移动。","副手按住握持键可缩放旋转，松开主手确认。","多幅重叠时点并排摆放，单幅可点移回面前。",9),
        Topic("图案贴墙","将有笔迹的画板选为当前画板，点图案贴墙。","指向足够大的墙面，查看位置，松手确认。","仅复制笔迹，原画板会保留。先显示并解锁笔迹。",9),
        Topic("单幅高清导出","选好画板，检查画层可见性和背景。","点高清 PNG，可输出长边 3072 像素的图片。","另存作品后还能回来修改笔迹和画板位置。",9)
    ),
    "作品" to listOf(
        Topic("保存与恢复","看历史页的写入状态和保存时间，失败可点重试。","同一房间可从近期草稿恢复，定稿请点保存作品。","再保存一次可留下新版本。草稿会轮换。",6),
        Topic("时间线与分支","在历史页拖动进度条，回到之前的画面。","从过去继续绘画会保留原路径并创建新分支。","最多六条分支。想长期保留某一步请保存作品。",6),
        Topic("找回作品","打开画廊，查看作品、收藏或草稿。","选中作品，到版本和导出，点时间查看旧版本。","误删可在回收站恢复。永久删除无法撤销。",7),
        Topic("立体预览与布展","选立体预览与回放，拖动旋转或按笔顺回放。","点原尺寸看细节，点回正让作品回到面前。","在作品库点布展，选一至三幅，进入展厅。",7),
        Topic("换一个房间","锁定新房间，在版本和导出点移入当前房间。","使用选区移动和缩放重新摆放可见笔迹。","原作不变。房间底色和画板底图不会一起搬移。",7),
        Topic("导出图片、模型和动图","PNG 用于图片，GLB 可在三维软件中打开。","笔迹延时 GIF 按创作顺序重绘，不录周围环境。","含房间底色的作品请回到原房间完整导出。",7),
        Topic("可编辑工程","在版本和导出选导出可编辑工程，得到 .bcp。","在另一台设备上点导入，选文件后查看作品库。","工程会打包关联图片，分享前记得检查参考图。",7)
    ),
    "对战" to listOf(
        Topic("经典占地","持续涂色扩大占地，留意地图上双方颜色变化。","连中同一只精灵三次，可击晕并夺回附近区域。","开启动态难度后，精灵会根据局势调整节奏。",8),
        Topic("精准射击","每按下一次计一发，松开才能再发。","外环 30、中环 60、靶心 100 分。","2.6 秒内连续命中，每次多加 10 分，最多 50 分。",8),
        Topic("增益与暂停","占地时找加号，精准模式留意金边目标。","增益持续六秒，可扩大范围、放慢目标或提高得分。","暂停时计时和增益一起冻结。",8),
        Topic("自由练习与复盘","精准模式点自由练习，不限时，也不计个人纪录。","结束练习后看落点与平均用时，红点表示脱靶。","经典占地结束后可回放，金色显示争夺区域。",8),
        Topic("挑战与个人纪录","今日挑战使用标准难度，时长为 90 秒。","常规对局按规则和时长分别记录个人最佳。","普通局不计入每日挑战，提前结算不刷新纪录。",8),
        Topic("邀请同伴","两台设备连同一局域网，各自锁定房间。","房主点双人，选择玩法并创建房间码。","同伴选发现的地址或手动输入，再填六位码加入。",8),
        Topic("准备与断线重连","同伴准备好后由房主开始，等待两端就绪。","留意延迟。短暂断线会尝试重连，请先留在原局。","结束后可重新准备，点回到创作继续对战前的画。",8)
    )
)

@Composable
internal fun ColumnScope.FieldGuide(exit:()->Unit) {
    var group by remember { mutableIntStateOf(Studio.guideLocation/100) }
    var step by remember { mutableIntStateOf(Studio.guideLocation%100) }
    SideEffect { Studio.guideLocation=group*100+step }
    val chapter=chapters[group].second
    val item=chapter[step]
    val tour by Studio.tour.state.collectAsState()
    val motion by Studio.introMotion.collectAsState()
    Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        chapters.forEachIndexed { i,c ->
            StudioKey(c.first,Modifier.weight(1f),group==i) { group=i; step=0 }
        }
        StudioKey("返回设置",Modifier.weight(1.48f)) { exit() }
    }
    Pane(Modifier.weight(1f).fillMaxWidth()) {
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Mark(listOf(Glyph.Orbit,Glyph.Hue,Glyph.Layers,Glyph.Room,Glyph.Gallery,Glyph.Match)[group],Ice,28)
            Label(item.title,23,bold=true,modifier=Modifier.weight(1f))
            Label("${step+1} / ${chapter.size}",15,color=Mist)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            repeat(chapter.size) { i ->
                Box(Modifier.weight(1f).height(4.dp).background(if(i==step) Ice else Mist.copy(.18f),CircleShape))
            }
        }
        Spacer(Modifier.weight(1f))
        Label(item.what,18,bold=true)
        Label(item.how,17)
        Label(item.tip,16,color=Ice)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            StudioKey("上一页",Modifier.weight(1f),enabled=group+step>0) {
                if(step>0) step-- else {group--;step=chapters[group].second.lastIndex}
            }
            StudioKey(if(group==chapters.lastIndex && step==chapter.lastIndex)"回到首页" else "下一页",Modifier.weight(1f)) {
                if(step<chapter.lastIndex) step++ else {step=0;group=(group+1)%chapters.size}
            }
            StudioKey("去试试",Modifier.weight(1.3f),true) {
                exit()
                when(item.page) {
                    4 -> Studio.setToolboxPageIndex(1)
                    5 -> Studio.setToolboxPageIndex(3)
                    6 -> Studio.setToolboxPageIndex(2)
                    7 -> {Studio.closeToolboxWindow(); Studio.openGalleryWindow()}
                    8 -> Studio.setAppMode(AppMode.BATTLE)
                    9 -> {Studio.setToolboxPageIndex(0);Studio.requestedShelf.value=4}
                    else -> {Studio.setToolboxPageIndex(0); Studio.requestedShelf.value=item.page}
                }
            }
        }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        StudioKey("重看开场",Modifier.weight(1f)) { Studio.showOpening() }
        StudioKey(if(motion)"开场动画 · 开" else "开场动画 · 关",Modifier.weight(1.3f),motion) {Studio.changeIntroMotion(!motion)}
        StudioKey("从头练习",Modifier.weight(1f),true) {Studio.enterStudio(true,true)}
        if(tour.resume!=null || tour.lesson!=null) StudioKey("继续练习",Modifier.weight(1f)) {
            if(tour.lesson==null) Studio.enterStudio(true) else Studio.closeToolboxWindow()
        }
    }
}
