
# 开发日志

### NeoForge 1.21.1 · 和谐介质
##### 2026.12.13

- 蓝图台改用 iMac G3 界面，造车台改用经典 Mac 界面。插盘和退盘动画沿用盘片配色。
- 新增和谐介质定制台，暂用铁砧模型。软盘支持 8 种外壳、4 种标签和 4 种滑盖配色，磁光盘使用 8 种自动配色。
- 物品名称可选自动添加介质后缀。作品名称与作者沿用 .crh 已有字段，作者留空时使用保存玩家的游戏昵称。
- 将外观索引保存在物品组件中。旧盘首次读取时补齐缺失的索引，兼容旧硬盘物品 ID。修改署名后可在蓝图台导出新文件。

### version 1.1.4-Serika-beta d.1557
##### 2026.12.11

添加方块（组）:

- 为 Minecraft 1.21.1 NeoForge 的 Create 6 兼容模块加入标准有砟轨、无砟轨和无枕轨，注册对应的 Create 轨道材质、未完成轨道物品及旧存档别名；标准轨支持直线与曲线道砟铺设，并可从背包选择铺面材料（HachimiYang）
- 加入与 Create 信号区段关联的通过信号机和可调整朝向、角度的色灯信号机，支持按行车方向显示信号状态并与和谐 CTCS-2 车载显示联动（HachimiYang）
- 在 SimuRail 兼容模块中加入 CRH2A 物理车头及其后置转向架控制方块、物理车钩和对应渲染；组装时检查车头结构是否完整，并保留原有 `hexie:` 方块标识用于旧存档识别（HachimiYang）

添加功能:

- 新增独立的 Create 兼容模块：将 Create 轨道图、曲线几何、车站及信号边界接入和谐列车运行系统；以影子列车同步 Create 的轨道占用、时刻表、导航和车厢交互，让和谐列车能够使用 Create 线路与调度功能（HachimiYang）
- 新增可拆卸的 Create 旧存档迁移模块，转换旧版 Create 编组、车厢与独立转向架，并将旧涂装、贴花、模型工作台及车型档案资源导入按内容哈希保存的新目录；记录已迁移对象避免重复转换，提供 `/hexie_migrate status`、`run` 和 `world_bogeys` 管理命令（HachimiYang）
- 扩展 Create 兼容至 RailX 轨道及 CEE 相关列车内容，补充道砟渲染、轨道识别、影子列车与线路桥接，修正旧编组迁移后的线路和车厢关联（HachimiYang）
- 新增 Sable、Simulated 与 SimuRail 兼容模块：对接 Sable 子世界中的列车方块渲染和交互，注册和谐转向架样式、SimuRail 轨道及物理车钩，并分别处理服务端与客户端初始化（HachimiYang）
- 新增 MTR 4.1 兼容模块：同步 MTR 轨道曲线、超高、车站、站台、线路与信号到和谐路网；和谐列车占用 MTR 轨道时向其信号系统登记，避免原生 MTR 列车与和谐列车互相放行（HachimiYang）
- 和谐列车接入 MTR 的到站信息与站台门：车载 CTCS-2 和乘客信息显示可读取 MTR 线路及站台数据，MTR 的 PIDS、到站投影及网页地图可显示和谐列车预计到站，停靠开门时联动附近的屏蔽门和安全门（HachimiYang）
- 模型工作台支持拖动调整侧边栏宽度，并在模型层级列表中拖拽重排或移入分组；同时缩小视角球与工具栏占位，改善编辑区布局（WillowKoishi）

修改机制:

- 将项目重组为 HeXie V3 多模块结构：抽出独立的 Java 17 `core`，集中管理列车运行、转向架、车钩、车体、交互、碰撞、存档、网络及渲染描述等共享逻辑，并通过平台接口连接游戏世界与加载器（HachimiYang）
- 分别建立 Minecraft 1.21.1 NeoForge 与 1.20.1 Forge 平台工程；将方块和实体注册、世界数据、客户端界面与渲染、列车控制、车站、标牌及随心工具等平台实现移入对应工程，Forge 工程补充相应的客户端与服务端入口（HachimiYang）
- 将公共资源、生成资源和九个内置车型包整理到共享资源目录；构建时合并各包的语言文件与创造模式目录，并为 Forge 1.20.1 转换配方、掉落表、进度及标签的数据路径和格式（HachimiYang）
- Gradle 增加 `compile1211`、`build1211`、`compile1201`、`build1201` 和 `buildAll` 等分平台任务；1.21.1 构建继续产出主模组、字体包与源码／美术源文件包，CI 改用 Java 17 与 21 并执行 `build1211`（HachimiYang）
- 将 Create 兼容、旧存档迁移、Sable／SimuRail 兼容和 MTR 兼容分别构建为可选模块，并打包进 1.21.1 NeoForge 主模组；缺少相应可选模组时不启动对应桥接，客户端渲染入口与服务端公共入口分开加载（HachimiYang）
- 调整列车车体、转向架、车钩和车内灯光的可见性与姿态更新；按编组结构及资源修订号复用未变化的渲染提交和转向架动画结果，减少重复生成整车模型数据（HachimiYang）
- 为 Create 信号与车站观察加入沿行车方向增量滑动的前方线路缓存，并优化轨道线路、列车同步和车厢交互的更新频率，减少复杂线路下重复扫描和同步（HachimiYang）
- 优化高面数车体模型、阴影和动态光照的绘制与缓存路径；世界光照区域按变化的区块增量更新，降低重复网格处理及光照上传开销（HachimiYang）
- 路网后端支持同时组合 Create 与 MTR 等多个兼容提供者，按轨道、节点和信号归属分发操作，避免不同线路系统在同一维度中互相覆盖（HachimiYang）

新增 / 修改美术资源:

- 新增预应力水泥接触网支柱的带底座、无底座模型及贴图，并补充 H 型钢支柱、底座的模型与贴图源文件（AlpacaEgg）
- 整理 25O 型客车的车体、车顶、端面、折叠门、空调、车窗与裙板模型和贴图源文件，移入普通客车美术素材目录作为后续制作素材（AlpacaEgg）
- 新增 25G 型客车手动塞拉门补充模型与贴图，包括翻板、支撑杆、登车梯和止动杆；补充 25B 型客车车体、端面、车顶、门、裙板及相关贴图源文件（AlpacaEgg）


---------

### version 1.1.3-Serika-beta d.1555
##### 2026.12.9

添加物品:

- 新增基于可选模组帕秋莉的《和谐图鉴》游戏内手册；安装帕秋莉后可用一本书和一粒铁粒无序合成，手册提供简体中文与英文内容（WillowKoishi）

添加功能:

- 《和谐图鉴》新增「入门、线路与轨道、车辆与编组、驾驶与运行、iTrains 工作室、随心工具、车型与常见问题」七个分类，共 49 篇条目，介绍铺轨、组装、驾驶、涂装、车型和兼容功能等操作，并通过相关条目互相跳转（WillowKoishi）
- 图鉴条目加入物品展示、合成配方、操作示意图与界面截图；README 同步补充手册的安装、获取方式及轨道和列车玩法说明（WillowKoishi）

新增 / 修改美术资源:

- 新增组装、车钩、站台高度等 3 张图鉴示意图，以及道砟、车厢流、图片贴花、随心涂板、车棚、万象方块和车窗等 8 张条目配图（WillowKoishi）

---
### version 1.1.2-Serika-beta d.1554
##### 2026.12.8

其他:

- 将开发版本号从 1.1.1-serika-beta 更新为 1.1.2-serika-beta（WillowKoishi）

---
### version 1.1.1-Serika-beta d.1553
##### 2026.12.7

修改机制:

- 随心涂板、车棚、万象方块与图片贴花的 PNG 统一改为按 SHA-256 内容哈希校验的追加式存储；服务端按世界、客户端按本地缓存分别保存，读取时核对文件内容与尺寸，发现损坏时可用正确图片修复而不依赖旧索引（WillowKoishi）
- 涂装图片缺失时，客户端将请求保留在队列并逐步延长重试间隔；服务端明确返回缺失哈希，并可向持有已校验本地副本的玩家请求回传，只恢复服务端已经登记的图片（WillowKoishi）
- 图片贴花增加缺失图片恢复流程：服务端仅接受此前请求过且内容哈希匹配的客户端副本，修复后重新同步给同维度玩家；贴花区块快照附带维度与修订号，忽略过期数据，并在区块卸载时清理客户端显示状态（WillowKoishi）
- 应用静置或 Create 组装车厢中的随心涂配置前，服务端先确认全部引用图片已经保存；缺图或保存失败时提示玩家并拒绝这次修改，避免把缺失纹理写入车厢或预设（WillowKoishi）
- 和谐渲染器为尚未取得的随心涂图片显示缺图材质，图片到达后再刷新；本地缓存图片不会因服务端清单变化被自动删除，减少断线、延迟同步和旧存档恢复时的贴图丢失（WillowKoishi）

其他:

- 将开发版本号从 1.1.0-serika-beta 更新为 1.1.1-serika-beta（WillowKoishi）

---
### version 1.1.0-Serika-beta d.1552
##### 2026.12.6

添加方块（组）:

- 新增「随心涂 · 万象方块」：六个表面均可自定义涂装，方块可朝四个水平方向放置；宽、高、深分别可在 1／16 至 32／16 方块间调整，三轴位移可在 ±16／16 方块内微调，并可切换无碰撞装饰模式，选取与碰撞范围随实际造型变化（WillowKoishi）

添加物品:

- 新增「随心涂 · 万象方块」物品和创造模式预设物品，物品模型按已保存的六面贴图及尺寸显示；随心画笔可对万象方块打开编辑器，或潜行吸取当前配置后刷写到其他万象方块（WillowKoishi）

添加功能:

- 万象方块编辑器提供可旋转的 3D 直接绘制视图与逐面 2D 画布，可对前、后、上、下、左、右六面使用画笔、橡皮、填充、直线、矩形和吸管，并支持翻转、旋转及撤销／重做（WillowKoishi）
- 六面贴图可选择全部独立、六面共用或顶底独立而四侧共用；UV 可选择按方块尺寸保持像素等比并在超过一格时平铺，或将整张贴图拉伸贴合当前表面（WillowKoishi）
- 编辑器可分别调整万象方块的宽、高、深和三轴位移，提供整块、细柱、小箱等尺寸预设及居中、贴底、贴背对齐；按住 Ctrl 拖动 3D 视图、滑块或步进按钮，可按 0.1／16 方块精细调整位置和大小（WillowKoishi）
- 万象方块支持从现有贴图提取底图、导入图片并裁切，以及命名保存创造模式预设；可将六面贴图、几何参数、UV 与面关联模式导出为 `.crhpanel` 文件或分享码，再从本地库、外部文件及剪贴板导入（WillowKoishi）
- 万象方块编辑器加入六种从世界位置飞入 3D 视图的入场动画，并与现有界面的神奇效果衔接；车厢板编辑器重排 Aqua 风格控件，车厢板与车棚编辑器新增可拖动的几何滑块及 Ctrl 精细调整厚度、偏移或墙高的操作（WillowKoishi）
- 列车悬挂表现新增低速横向轻摆，以及起步、制动时的纵向晃动和车体俯仰；两列车车钩连接时按合并前的速度差产生压缩与回弹，并避免把连接瞬间的速度变化重复当作制动（WillowKoishi）
- 玩家站立或乘坐已组装车厢时，第三人称角色模型及装备跟随车厢的蛇行横移与倾斜；保留玩家原有朝向和头部动画，并校正潜行位置，避免角色脚部与车厢地板错位（WillowKoishi）

修改机制:

- 万象方块的静置方块与 Create 组装结构均可编辑并同步配置；服务端校验涂装贴图与参数，世界、组装列车及物品栏按同一六面几何绘制，贴图继续使用按内容哈希保存和按需传输的机制（WillowKoishi）
- `.crhpanel` 增加万象方块类型，保存六面贴图映射、尺寸、位移、UV 模式、面关联方式及预设信息；创造模式目录和预设列表按车厢板、车棚、万象方块类型区分显示（WillowKoishi）
- 蛇行动画增加与行驶距离连续关联的低速摆动相位，并将纵向位移与俯仰纳入车体、转向架及车钩的显示姿态；列车重定位时重置速度历史，避免将瞬时线路变化误判为加减速（WillowKoishi）
- 转向架部件渲染保留模型矩阵中的拉伸与斜切：刚性部件继续复用共享网格，连杆等非刚性部件按实例更新顶点；原生和 Iris 渲染路径仅对发生形变的部件使用顶点更新流程（WillowKoishi）

其他:

- 将开发版本号从 1.0.4-hoshino-beta 更新为 1.1.0-serika-beta（WillowKoishi）

---
### version 1.0.4-hoshino-beta d.1550
##### 2026.12.4

添加方块（组）:

- 新增「随心涂 · 车厢板」方块，以 25G 车厢板为默认外观，支持六个放置朝向；板厚可在 1／16 至 16／16 方块间调整，并沿板面法线前后平移，碰撞与选取范围随实际板形变化（WillowKoishi）
- 新增「随心涂 · 车棚」方块，以 25G 车棚为基础，分为墙板、檐顶与弧冠三个可涂装区域；可调整墙板高度、整体上下偏移、雨檐开关及颜色，和谐扳手可切换完整弧顶与空调切顶形态（WillowKoishi）
- 新增「忘了」模型工作台方块及跨格碰撞代理方块；放置后可进入 3D 建模工作区，碰撞代理随模型中的碰撞箱自动建立并指向工作台本体（HachimiYang）

添加物品:

- 新增「随心涂 · 车厢板」物品与「随心画 · 涂装画笔」；画笔可打开已放置或组装车厢中的车厢板编辑器，对空气右键可进入画室，潜行右键可快速刷写当前涂装（WillowKoishi）
- 新增「随心涂 · 车棚」物品与可保存涂装的预设物品，物品及放置预览按实际车顶造型和贴图显示；可沿现有车棚方向辅助扩展放置（WillowKoishi）
- 新增「忘了」模型工作台物品；对方块表面使用可放置工作台并立即打开编辑器，对已有工作台或其碰撞代理使用可继续编辑原模型（HachimiYang）

添加功能:

- 随心画编辑器提供 16×16 或 32×32 像素画布，可分别绘制正面与背面；支持画笔、橡皮、填充、直线、矩形、吸管、翻转、90° 旋转、网格和撤销／重做，并实时预览板厚与位置（WillowKoishi）
- 车厢板背面可选择独立内壁、镜像正面或 25G 默认内壁；可从已有和谐车厢板提取贴图作为底图，也可导入本地图片，拖动与缩放裁切后选择覆盖或透明叠加（WillowKoishi）
- 编辑器增加六面 3D 直接绘制与 2D 展平视图；上、下、左、右四个厚度侧面可使用自动纯色、四侧统一或各侧独立涂装，并可将正面边缘颜色延展到侧面（WillowKoishi）
- 涂装可命名保存为创造模式物品栏中的预设，预设物品按实际六面纹理、厚度及偏移显示；画笔可吸取现有车厢板配置，再将当前涂装快速应用到其他板上（WillowKoishi）
- 新增 `.crhpanel` 板材分享与导入界面：可导出到本地 `CRHpanel` 文件夹、复制或粘贴分享码、导入外部文件，并在本地板材库中预览、载入和删除（WillowKoishi）
- 打开随心画编辑器时，车厢板可从游戏世界中的原位置以六种随机入场动画飞入 3D 画布，包括回旋、滚转、四角步进与末影瞬移等效果（WillowKoishi）
- 随心涂车厢板支持沿现有车厢板平面辅助扩展放置；放置前显示带有实际涂装、厚度和偏移的半透明预览（WillowKoishi）
- 「随心涂 · 车棚」编辑器支持在 3D 车顶上直接绘制，或在 2D 展平画布中编辑外墙、内墙、斜肩、内顶、空调平台和弧冠；较宽表面自动衔接侧段与中段的独立贴图，并提供 16×16、32×32 两种分辨率（WillowKoishi）
- 车棚编辑器可从现有贴图提取底图、导入图片并裁切、保存创造模式预设；车棚配置可通过 `.crhpanel` 文件或分享码导出与导入，包含各面贴图、车顶几何和颜色参数（WillowKoishi）
- 「忘了」建模工作区支持导入 Blockbench `.bbmodel`、OBJ、Minecraft 方块模型 JSON 及 glTF／GLB；可为模型和组替换贴图，在大纲中建立组与基础立方体、嵌套或复制部件，并使用移动、旋转、缩放工具及撤销／重做编辑（HachimiYang）
- 模型工作台可将顶层模型设为固定部件或运动车门，为车门编辑开合关键帧并播放预览；支持手工添加或按模型包围盒生成跨格碰撞箱，分别调整位置和尺寸（HachimiYang）
- CRH1A 驾驶台新增左右车门按钮；点击后按驾驶员对应侧统一开关客室门，静置车厢与 Create 组装列车均可操作，停站自动开门后仍可由驾驶台手动控制（FlycatFeimao）
- 组装列车新增随行驶速度增强的蛇行与悬挂晃动表现：车体产生小幅横移、偏航和侧滚，转向架以较快频率横摆；同一编组沿线路使用连续的摆动相位，连接处的车厢运动相互约束（WillowKoishi）
- 车辆配置新增蛇行动画开关、强度、无动力编组的参考速度及驾驶视角跟随强度；低速时逐步淡入，停车、脱轨或暂停运动时逐步消退（WillowKoishi）

修改机制:

- 随心涂图片以 SHA-256 内容哈希保存在世界数据中；服务端维护预设和图片引用，客户端登录时先同步清单，再按需批量获取缺少的图片并使用本地磁盘缓存，未被引用的图片在宽限期后清理（WillowKoishi）
- 在 Create／快照组装车厢中修改随心涂板时，将配置写回结构方块、动作部件和更新标签，并向追踪该车厢的客户端同步；静置方块与预设保存也由服务端校验和持久化（WillowKoishi）
- 随心涂板使用独立的像素贴图缓存与六面网格，在世界、组装车厢及物品栏中按自定义纹理绘制；网格在随心贴挖孔与图片贴花处理前编译，使车窗和贴花也能作用于随心涂板（WillowKoishi）
- `.crhpanel` 采用带板材类型、几何参数、面纹理映射及元数据的二进制格式；相同纹理去重后逐张选用更小的无损压缩方式，并提供校验与版本兼容检查（WillowKoishi）
- 随心涂车棚的静置方块、组装车厢、3D 编辑视图及物品预览共用车顶几何；编辑结果写回服务端与 Create 结构并同步给追踪玩家，车顶贴图继续通过世界图片库和本地缓存按需传输（WillowKoishi）
- 模型工作台将导入的网格与贴图按内容哈希保存到世界数据，并通过分块网络包按需传输；工作台配置、车门状态及跨格碰撞代理随静置方块和 Create 组装结构同步，开门时释放对应碰撞（HachimiYang）
- 将模型工作台及车门动画接入和谐渲染器；驾驶台部件、车钩附属件、车号与车厢标记改由共享渲染组绘制，并为已由渲染器接管的方块实体增加提前跳过路径，减少重复绘制（HachimiYang）
- 调整动态阴影与世界光照缓存，扩大移动光照采样范围并沿行车方向提前采样；优化太阳阴影与点光源阴影的更新和采样，减少高速列车光照跳变及室内漏光（HachimiYang）
- 蛇行动画按编组牵引力与运行阻力估算参考速度，无法求得时采用配置中的回退值；转向架的相位随实际行驶距离推进，并在传送或线路突变时过滤异常位移，避免画面突然跳动（WillowKoishi）
- 车体与转向架的蛇行偏移仅用于显示，不改变轨道求解和游戏坐标；车钩位置按显示姿态重新计算并限制连接处的相对摆动，驾驶视角、乘坐位置及车厢部件交互也跟随显示姿态（WillowKoishi）
- 服务端将车体和转向架的蛇行状态随车厢快照同步，客户端在相邻快照间插值并补算高频转向架摆动；线路域合并或转移时延续当前动画状态，避免重新起振（WillowKoishi）

新增 / 修改美术资源:

- 将 25G 客车 KLD29、KLD40 空调物品在车型与工具分类中的动态背景改为新蓝色十帧贴图（WillowKoishi）
- 更新 25G 客车车棚侧段与中段的美术源贴图，作为随心涂车棚默认外观的参考（WillowKoishi）
- 新增 SS7D 机车翻新用 Blockbench 模型源文件及 26 张部件贴图，覆盖车顶空调、绝缘子、车体板件、车门、转向架、车钩、底部设备与铭牌等；另补充一张同目录美术图片（AlpacaEgg）
- 为 CRH1A 驾驶台左右车门按钮补充独立 OBJ 模型、模型定义和物品模型部件（FlycatFeimao）
- 新增 25O 客车完整 Blockbench 模型源文件及车窗、车棚、端面、折叠门、车体板件、空调和地板等 36 张贴图源文件；仓库中另保留一份同套美术文件副本（AlpacaEgg）
- 新增预应力水泥接触网支柱的带底座与不带底座两版 Blockbench 模型，以及支柱和底座贴图源文件（AlpacaEgg）

其他:

- 将开发版本号从 1.0.3-hoshino-beta 更新为 1.0.4-hoshino-beta（WillowKoishi）

---
### version 1.0.3-hoshino-beta d.1549
##### 2026.12.3

添加功能:

- `iTrains` 的「总体状态」页面为已组装的动态车厢加入可交互 3D 预览：可旋转视角、沿轨道平移、缩放，并切换车壳与车顶的显示；切换车厢时显示沿轨道方向的过渡动画（WillowKoishi）
- 在 3D 预览中点击可编辑部件，可打开显示当前数值的 Aqua 风格菜单并跳转到对应设置；随心贴与随心放部件可在原有平面上直接拖动，默认按 0.5 米对齐，按住 Ctrl 时以 1／16 方块精细对齐（WillowKoishi）
- `iTrains` 界面加入仿 macOS Dock 的「神奇效果」开合动画：窗口从玩家当前快捷栏或副手中的物品位置展开，关闭时收回；动画期间暂时屏蔽界面输入，再按 Esc 可立即结束关闭动画（WillowKoishi）
- Create 蓝图导出可携带选区内的万象车窗、图片贴花及其图片数据；蓝图预览会显示车窗对方块模型的挖孔和贴花效果（WillowKoishi）
- 内置渲染器的完整画质路径加入物理天空、积云与卷云、远景空气透视、屏幕空间反射、雨天湿润反射、泛光和色调映射效果（HachimiYang）
- Sodium 视频设置中的「和谐渲染器」页面新增按天空与云层、阴影、光照与反射、后处理、性能预算分组的画质选项，可调节云层模式、阴影距离与柔和度、反射质量、曝光和泛光等参数（HachimiYang）

修改机制:

- 从 Create／快照车厢提取车壳、内饰、随心贴及随心放部件的实时快照，在独立预览场景中按材质绘制并通过碰撞形状拾取部件；部件变化时更新预览内容（WillowKoishi）
- 3D 预览的拖动操作由服务端核对当前菜单、车厢和部件后写回组装结构；随心放参数同步更新结构方块、动作部件及更新标签，再向追踪该车厢的客户端广播，刷新 Create 与和谐渲染（WillowKoishi）
- 修正结构模板放置后的随心贴恢复时机；复制模板时一并收集跨出模板边界但覆盖模板范围的车窗与贴花，并保留符合单图大小限制的贴花图片，粘贴到新世界时重新保存图片数据（WillowKoishi）
- 为神奇效果新增专用着色器，将界面截图按曲线逐像素收放，保留圆角与阴影并用缩小时的纹理过滤减少闪烁；着色器不可用时改用细分网格绘制动画（WillowKoishi）
- 在 Create 最终写出蓝图时重新收集随心贴；单人游戏优先从内置服务端读取完整数据，导出前检查贴花图片是否齐全，避免把客户端尚未同步完成的贴花写成缺图蓝图（WillowKoishi）
- 为 Create 蓝图预览建立独立的随心贴裁切缓存与贴花网格，按蓝图方块的实际模型生成车窗孔洞和贴花；预览结束时释放缓存，避免影响真实世界的区块裁切状态（WillowKoishi）
- 将完整画质与 Iris 路径的同款车厢、车门和其他高面数模型改为共享索引网格，通过 GPU 计算可见性、选择细节层级并实例化批量绘制；新增按模型内容建立的磁盘缓存，减少重复网格编译（HachimiYang）
- 调整静态地形与车厢的阴影数据：原版及模组非整方块按实际模型与镂空贴图投影，区块变化时增量更新缓存；点光源优先保留影响当前区域的灯具和阴影，减少无关区域重绘（HachimiYang）
- 将世界方块、车头及组装列车的转向架接入统一渲染组，复用普通与镜像部件模型；移动转向架只更新姿态，避免每帧重建几何或与原有绘制路径重复渲染（HachimiYang）
- 为方向牌等文字渲染加入共享贴图图集与缩小纹理层级，并缓存 CRH2 车厢面板是否需要文字及标记覆盖层的判断，减少相同文字与空面板的重复处理（HachimiYang）
- 优化快照车厢的客户端动作部件与位姿缓存、转向架同步和大型车站车壳检查；读取车辆存档时直接校验已保存的车体、转向架和车钩位置，避免因重新求解的微小误差拒绝有效位置（HachimiYang）
- 调整水面与玻璃的屏幕空间反射：使用含物理天空和云层的全分辨率场景快照，并按真实水柱深度计算透光与水面反射，减少水面下方方块被误判为反射目标的情况（HachimiYang）
- 将世界光照采样体积扩展至 128×48×128，并按镜头移动速度提前覆盖前方区块；移动列车灯具优先刷新阴影，减少高速行驶时光照边界跳变和车灯阴影滞后（HachimiYang）
- 优化完整画质与 Iris 的实例化绘制，批量上传车厢姿态并复用相同车厢的刚性网格；为已接管的车门和随心放模型增加快速跳过路径，减少重复绘制及每帧分配（HachimiYang）

新增 / 修改美术资源:

- 新增用于车窗透明度渲染的玻璃贴图 `window_glass_alpha.png`（HachimiYang）

其他:

- 将开发版本号从 1.0.2-hoshino-beta 更新为 1.0.3-hoshino-beta（WillowKoishi）
- 恢复仓库中的 Unix Gradle 启动脚本 `gradlew`（WillowKoishi）


---
### version 1.0.2-hoshino-beta d.1548
##### 2026.12.2

添加物品:

- 将「车厢管理板」更新为 `iTrains` 物品，使用新的物品图标与界面，并为旧 `carriage_board` 注册名保留兼容别名（WillowKoishi）

添加功能:

- 为万象车窗、图片贴花、硬座与软座随心放工具，以及 25G 客车 KLD29、KLD40 空调物品添加十帧「精锐物品」动态背景；在容器物品格、快捷栏和副手槽显示，背景随时间独立播放（WillowKoishi）
- `iTrains` 以 Aqua 风格界面编辑静置车厢或已组装列车，保留逐节车厢的信息牌、车号、端面标记、外观及转向架参数编辑和模板功能（WillowKoishi）
- `iTrains` 支持在组装列车的车厢条中拖动调整编组顺序，或将单节车厢翻转 180°；操作前检查相邻车钩及线路约束，并将服务端处理结果同步回界面（WillowKoishi）
- 「总体状态」页汇总列车与车厢名称、方块数量、车厢长度、换长和转向架信息；显示方向水牌预览，点击指标可跳转到对应车厢及编辑项（WillowKoishi）
- 为和谐扳手与 `iTrains` 物品补充十帧紫色动态背景，并在创造物品目录中登记贴图与播放间隔（WillowKoishi）

修改机制:

- 创造物品目录支持用 `gui_background` 为指定物品声明背景贴图、帧数和帧间隔；构建时合并并检查声明及纵向逐帧贴图的尺寸，贴图变动也会重新触发校验（WillowKoishi）
- 将原车厢管理板的资料、菜单、网络包、静态车厢目标及 Create 组装列车目标整理到 `itrains` 代码模块；编组重排与翻转由车辆运行层统一计算并在成功后更新组装列车状态（WillowKoishi）
- 将 Create 列车间的碰撞检查延后到所有车辆运行域完成本刻位置同步之后；同一运行域内的低速接触与待连接车钩交由车辆运行层处理，并用实际车体线段距离排除并行弯道上的误判碰撞（HachimiYang）
- 修正列车翻转或重编组后的 Create 控制状态继承：同步反转速度、目标速度、倒车标记和目的地相对方向；脱轨状态解除时清理车辆运行层的脱轨记录（HachimiYang）
- 改进车钩与转向架约束求解：在坡度变化和轨道曲线处搜索可行车钩位置，检查连接断开结果，失败时保留上次有效的转向架游标，避免无效位置持续向线路外漂移（HachimiYang）
- 轨道线路更新改为先确认列车实际占用的完整轨段，再按前后瞭望距离保留仍有效的相邻线路；遇到前方断轨时截断失效部分，并在路网拆分或合并后重新匹配仍被占用的轨道（HachimiYang）
- 调整转向架、车体和车钩的求解顺序，按有限次数迭代完成车体姿态及中间转向架定位，并以最终车体姿态检查车钩断开阈值，减少曲线、高速和翻转后的求解停滞（HachimiYang）
- 修正 Create 扳手重新放置列车后的线路重绑定和双向线路延伸，清除旧的延伸尝试与停车速度记录；车厢位置变化时立即同步实体，并以统一求解时刻标记整列车厢的运动帧，减少高速运行时的前后车厢插值错位（HachimiYang）
- 为高面数模型建立共享的索引网格与多级细节模型，复用相同模型的顶点、索引和阴影数据；渲染器按不透明、镂空及半透明材质分批提交，降低同型车厢和车门重复占用的显存与绘制开销（HachimiYang）
- 将组装列车的静态车壳、窗洞、贴花、目的地牌及随心放模型合并到车厢根渲染组；动画车门作为附着于车厢的子组更新姿态，世界中的车门也接入同一渲染与阴影流程，避免重复绘制及逐帧重建网格（HachimiYang）
- 调整车厢门窗等镂空模型的编译与阴影绘制：保留斜切、退化和高面数 OBJ 几何，由 GPU 按贴图透明度裁切；对实心和镂空三角形分别绘制阴影，减少窗框边缘缺损与阴影误遮挡（HachimiYang）
- 将世界光照采样改为随镜头移动的固定大小区块对齐体积，复用重叠区域并按脏区块增量上传；动态列车阴影网格和共享模型阴影数据按版本缓存，减少列车移动时的整片光照重建（HachimiYang）
- 优化日月及点光源阴影的缓存、采样器状态与图形接口调用，点光源阴影图更新时避免复用被替换光源的旧数据，并保持移动灯具已有的有效阴影，减少闪烁和渲染状态干扰（HachimiYang）
- 将 `iTrains` 的车型、方向水牌、车号、速度牌、现代标记、面板文字、电子车号、车头车号、25G 端面、外观和转向架参数拆成独立数据类；手持物品模板单独读写，并继续识别旧车厢管理板模板数据（WillowKoishi）
- 将静置车厢和 Create／快照组装车厢的目标扫描、数据读取、分类写回分别拆成组件；组装车厢的修改同步写入 Create 保存的结构数据并集中通知客户端，静置车厢继续按玩家权限和选中类别更新（WillowKoishi）
- 将 `iTrains` 界面拆为独立 Aqua 控件、逐类编辑面板、逐节车厢草稿及编组条；切换车厢时分别保留编辑内容和滚动位置，编组拖动时预览车钩兼容性与服务端处理结果（WillowKoishi）

新增 / 修改美术资源:

- 新增 CRH3C 车头 Blockbench 源模型与车头、侧面及拆件贴图；本阶段为美术资源（WillowKoishi）
- 新增 `iTrains` 的 Aqua 风格界面贴图及物品图标（WillowKoishi）

其他:

- 将开发版本号从 1.0.1-hoshino-alpha 更新为 1.0.2-hoshino-beta（WillowKoishi）

---
### version 1.0.1-hoshino-alpha d.1547
##### 2026.12.1

修改机制:

- 调整内置渲染器与 Iris 着色器包、Flywheel、Sodium 及 Veil 的衔接：仅在合适的渲染路径修改着色器，停用自定义光照时清理采样器状态，并按区块区域更新几何与光照缓存（HachimiYang）
- 修正 Iris 阴影绘制期间的视口与帧缓冲状态处理，分别适配不透明和半透明几何；半透明阴影绘制避开会覆盖阴影贴图目标的渲染路径（HachimiYang）

新增 / 修改美术资源:

- 新增 25B 客车整车 Blockbench 源模型，补充侧车棚、端面、折页门、登车梯、上下厢板及车底贴图，并集中整理相关 25G 部件和詹氏车钩素材；本次为美术源资源（AlpacaEgg）

其他:

- 将开发版本号从 1.0.0-hoshino-alpha 更新为 1.0.1-hoshino-alpha（WillowKoishi）

---
### version 1.0.0-hoshino-alpha d.1545
##### 2026.11.29

添加方块（组）:

- 新增 CR200J 车头与面板方块，分别拆出车头方块、面板方块组、车头方块实体和专用渲染器（HachimiYang）
- 新增 25G 客车 DC600 地板方块，支持独立侧梁与车底设备状态；和谐扳手可切换设备及朝向，组装为 Create 车厢后仍可交互（WillowKoishi）
- 新增 25G 客车上、下车厢板，以及侧车棚和中间车棚，配套注册方块、物品、方块状态、模型、贴图、战利品表与车厢部件目录（WillowKoishi）
- 新增「随心放」方块与物品，首批可放置硬座、软座模型，并为方块配置独立实体与渲染（HachimiYang）
- 新增 25G 客车 KLD29、KLD40 两款车顶空调方块，配备独立模型、贴图、物品、战利品表和车厢部件数据（WillowKoishi）
- 新增 25G 客车折页门登车梯；关闭时为完整方块，开启后露出台阶，世界方块和组装车厢均可操作（WillowKoishi）
- 新增 25G 客车双格折页门，门扇沿窄门柱向内旋转，支持世界方块和组装车厢中的开关操作（WillowKoishi）
- 新增 25G 客车 DC600V 端面方块，包含端墙、风挡、车钩、空气软管及 110V／DC600V／控制电缆等部件，并提供车型专属渲染（FlycatFeimao）

添加物品:

- 随心贴（`custom_sticker`），支持在任意未组装世界方块或物理结构表面放置参数化几何车窗与自定义图片贴花，并纳入主创造物品分类（HachimiYang）
- 新增「车厢管理板」物品（`carriage_board`），用于集中编辑单节车厢的信息牌、车号、文字与外观（FlycatFeimao）
- 将随心贴分为「万象车窗」（`window_sticker`）和「图片贴花」（`custom_sticker`）两件专用物品；随心放的硬座和软座也各有独立物品与图标（FlycatFeimao）

添加功能:

- 首次进入标题界面时显示 v1.0 系列早期开发版本的稳定性提示，提供中、英、法、西、德、日六种语言文本及确认按钮（WillowKoishi）
- 创造模式物品栏加入可随九列物品网格滚动的整行分类横幅，提供建筑方块、内饰、餐饮、工具等分类图片；横幅占位不作为可拾取物品，也不显示物品提示（FlycatFeimao）
- 分类横幅改为前景、中景、远景分层绘制，并修正横幅随物品栏滚动时的位置；25G 客车分类补充现有车型与新比例车型横幅（FlycatFeimao）
- 25 系客车创造物品栏改用连续滚动布局，左侧分类按钮与横幅定位同步，支持在各车型分组之间直接滚动（FlycatFeimao）
- 「随心放」物品对空气右键可选择硬座或软座模型，对方块右键可放置；按住 Ctrl 可使用 16×16 精细对齐网格，右键已放置方块可调整模型、旋转角度及三轴偏移，并显示实时预览（HachimiYang）
- 「随心放」硬座模型支持乘坐位置随方块变换，并同步放置、模型选择与编辑参数至服务端及客户端（HachimiYang）
- 驾驶 HUD 改用圆角渐变面板；进入新的驾驶台乘坐会话时显示带弹跳、短暂驻留与淡出的操作提示（FlycatFeimao）
- 随心贴支持「万象车窗」与「图片贴花」两种模式：右键空气或潜行右键方块可打开模式与参数设置界面（`StickerModeScreen`），按住 Ctrl 可开启 16×16 精细对齐网格与边距 HUD 提示，右键白刷子可移除对应表面上的随心贴（HachimiYang）
- 随心贴几何车窗模式支持调整边框颜色、玻璃颜色与透明度、边框粗细、圆角半径、宽高及平面偏移，可跨多方块或偏移至相邻方块放置；右键已放置车窗可进入自由视角编辑模式（`StickerEditorScreen`），支持 WASD／空格／Shift 移动镜头、右键切换视角锁定与光标解放、拖拽 3D 上下左右箭头手柄或通过可拖动参数面板实时调整（HachimiYang）
- 随心贴图片贴花模式支持通过系统文件对话框或输入路径载入 PNG／JPG／BMP 本地图片预览，支持滚轮缩放与 Ctrl + 滚轮旋转；右键方块确认后按 SHA-256 内容寻址上传并持久化至服务端 `<world>/data/hexie_stickers/`（单图上限 2 MiB），并按需同步至区块内的其他客户端（HachimiYang）
- 车厢管理板可对世界中静置的单节车厢及组装后的 Create 车厢打开统一编辑界面；侧栏按实际扫描到的部件显示车厢类型、漆牌、车厢号、速度牌、现代车身标记、面板文字、电子车号、车头车号和外观九类设置，并可逐类选择应用或保存模板（FlycatFeimao）
- 随心放的精细放置改为定位到光标命中的具体碰撞箱表面，支持内凹、台阶等非整方块表面；预览位置与实际放置位置按同一表面计算（WillowKoishi）
- 车厢管理板支持对整列已组装的 Create／快照列车逐节选择和编辑，分别保存各节车厢的草稿与类别选择，并标明机车、头车等车厢角色（FlycatFeimao）
- 车厢管理板新增逐个转向架的纵向偏移与反向设置；切换车厢时保留各车厢草稿与各转向架的独立参数（FlycatFeimao）
- 25G DC600V 端面可编辑左侧车辆基本参数、右侧 A1—A5 检修记录、两端端位号及铁路徽标颜色；相应文字和标记在世界方块及组装车厢上渲染，也可纳入车厢管理板批量编辑（FlycatFeimao）

修改机制:

- 将车辆与转向架按车型归入独立车包源目录；构建配置统一登记 CRH1A（`crh1a`）、CRH2A（`crh2a`）、CR200J（`cr200j`）、25 系客车（`series25`）、韶山 7D（`ss7d`）、东风 11G（`df11g`）、和谐 3D（`hxd3d`）及前进型蒸汽机车（`qj`）八个内置车包，并分别纳入 Java 源码、资源和数据生成读取路径（HachimiYang）
- 本次提交实际迁移与调整的车包文件集中在 CRH1A 和 CR200J：CRH1A 车头、端面、地板、驾驶台、门及相关部件代码和资源归入 `packs/crh1a/`；CR200J 车头与面板代码、模型贴图、方块状态和配方等资源归入 `packs/cr200j/`。其余六个车包已纳入统一构建入口，但本次提交没有相应的 `packs/` 文件迁移（HachimiYang）
- 将 CRH1A 的车头几何、车门主体与成员方块、门几何和修复逻辑、端面、地板、驾驶台、头车转向架及车钩等实现按职责拆为独立类；另将车门交互、驾驶台控制与手柄、头车方块实体，以及车门、头车、端面、车钩、照明和静态车厢段渲染分别拆分，便于按功能维护（HachimiYang）
- 将渲染实现和资源集中到 `renderer/` 渲染域；车包内仍可保留车型专属渲染类，并通过构建源目录统一编译；注册 ID 和资源路径继续使用 `hexie` 命名空间，保持既有存档兼容（HachimiYang）
- 将通用实现按 `core`、`bridge`、`railway`、`vehicle`、`world`、`interaction`、`sync`、`ui`、`render`、`compat` 十个代码域组织：核心域不依赖其他模组代码，桥接域只依赖核心与自身，业务域通过桥接接口协作；`Main.java` 作为组合入口连接各域（HachimiYang）
- 新增 Gradle `checkDomainBoundaries` 校验任务，扫描源码及车包，限制跨域导入、全限定类名和对 `Main` 的引用，并将 Create、Flywheel、Catnip、Registrate 等可选库引用限定在兼容与渲染相关位置；该任务接入 `check` 和 `jar`（HachimiYang）
- 新建 `packs/carriage25/` 车包，将 25G 地板、车厢板、车棚的实现、Create 组装交互、资源及 GameTest 放入同一车包；Gradle 将该包加入源码、资源和车厢部件目录合并流程（WillowKoishi）
- 将创造模式分类改由车包内的 `creative_catalog` 数据声明驱动，构建时合并各车包的索引、横幅、分类与物品清单；原车厢部件目录保留兼容入口（FlycatFeimao）
- 调整内置渲染器的光照与阴影实现，加入几何体驱动的日月阴影和点光源阴影、动态组装结构的阴影网格，并让 Sodium 地形、车厢外壳、Flywheel 列车及 Sable 船舶共用光照路径；增加关闭渲染增强的预设（HachimiYang）
- 扩展内置渲染器的点光源容量与阴影覆盖范围，调整车厢模型光照采样及顶灯投影，并针对 macOS 图形环境选择兼容路径（HachimiYang）
- 调整随心贴在区块网格与组装结构上的裁切和渲染桥接，更新 Sodium 相关 Mixin，修正贴花与车厢外壳的渲染衔接（HachimiYang）
- 为随心贴加入基于区块附件的数据持久化、跨区块影响索引及客户端动态贴图缓存；通过 `MixinSectionCompilerCut`、`MixinBlockOcclusionCut` 与 `BlockModelCutter` 在区块网格编译阶段对普通方块及多方块／曲面 OBJ 车厢外壳执行共面单层与零厚度实时挖孔，自动生成孔洞内壁、三维圆角窗框与半透明玻璃并避免内部区块被遮挡剔除；已放置的图片贴花接入内置 `renderer/` 渲染域并按真实表面裁切贴合绘制（HachimiYang）
- 车厢管理板将静态车厢及 Create 组装车厢的目标发现、文字与标记更新、模板数据、菜单和网络包拆分到相应代码域；批量操作只作用于选中的单节车厢及勾选类别（FlycatFeimao）
- 25G 车顶空调沿用随心放的模型变换机制，按模型边界提供完整碰撞与选取范围，并使用较小的放置参考范围；随心放方块与物品限定各自允许使用的模型（WillowKoishi）
- 两种随心贴物品分别固定车窗与图片贴花模式；服务端按玩家手持物品校验图片上传和贴花更新请求。随心放硬座、软座分别固定模型，移除放置前的模型选择界面，已放置物品的编辑界面保留旋转与位置偏移（FlycatFeimao）
- 将车厢管理板的编辑目标从单节扩展为整列车厢，在菜单、网络包和界面中传递车厢索引；静态车厢继续作为单节目标处理（FlycatFeimao）
- 25G 端面将车钩交互、组装车厢操作、软管与电缆渲染及端面文字数据分别接入车包模块，并按端面状态保存和同步自定义标记（FlycatFeimao）
- 将随心贴数据写入结构模板，并在原版结构放置、Create 创造模式直接放置及蓝图炮打印完成后恢复；同步处理结构镜像和旋转时随心放方块的朝向与偏移（FlycatFeimao）

修复问题:

- 修正 macOS 下 Flywheel／Sable 相关渲染兼容问题及随心贴设置界面的模糊效果（FlycatFeimao）
- 为内置渲染器生成的动态贴图设置多级纹理过滤与边缘采样，改善贴图缩小时的显示效果（HachimiYang）
- 调整 25G 中间车棚模型及碰撞高度，并同步更新对应 GameTest 的几何预期（WillowKoishi）
- 修正随心贴对门、标牌、端面及座椅等可交互方块的右键优先级，使放置或编辑在首次点击时即可触发；将双格车门列入 Create 蓝图处理的易碎方块范围（FlycatFeimao）
- 修正关闭端面文字编辑界面后鼠标回中造成的镜头跳动，并调整组装车厢中端面车钩交互与文字叠加渲染（FlycatFeimao）
- 将随心贴编辑器、设置界面、精细对齐提示和图片读取错误提示改为使用多语言文本（WillowKoishi）

新增 / 修改美术资源:

- 扩充 25G 客车整车与 DC600 地板的 Blockbench 源模型，补充空调、蓄电池、逆变器、制动设备、真空集便器、端面、折页门、车棚和车厢板等贴图（WillowKoishi）
- 补充 25G KLD29、KLD40 空调模型及贴图，并调整中间车棚 OBJ 模型与空调源贴图（WillowKoishi）
- 补充 25G 折页门、登车梯和 DC600V 端面的开合、镜像及拆件模型与贴图，并更新 25G 车厢美术源图（WillowKoishi、FlycatFeimao）
- 更新万象车窗、图片贴花、硬座与软座随心放物品图标，以及多款客车、动车组、机车的创造栏横幅和侧栏图标（FlycatFeimao、WillowKoishi）

移除内容:

- 剥离 Create 兼容模块并将轨道、信号机及半成品迁移至 `create_*` 注册名后，移除旧 `standard_track`、`ballastless_track`、`tieless_track`、`hx_semaphore` 战利品表、旧无砟／无枕轨道半成品物品模型，以及 12 个依赖机械动力或旧路径的合成配方（涵盖 25B/G/K 原色端面、25 系车顶空调与水箱、轨道、耐候钢块搅拌／压板与 25Z 地板地毯搅拌配方）（HachimiYang）
- 随代码域与 Mixin 体系重组，移除约 20 个不再使用的旧 Mixin 与访问器（包括 `MixinBlockControlClip`、`MixinBlockControlPicking`、`MixinDoorInteractionPacket`、`MixinDriverSeat`、`MixinPhysicalCouplerRedstone`、`MixinCarriageCamera`、`MixinTrainHudDirection`、`MixinTrackGraphVisualizer`、`MixinCRH1DoorRenderContext` 等）（HachimiYang）

其他:

- 与 `8b48756` 的转向架美术资源提交区分：该提交补充 209P、CW-2、SW160、SW220K 转向架模型与贴图及椅子 22 源模型；本次 `c0dd3b8` 主要完成车包目录、功能域和构建入口重组，并未把这些美术源模型当作车型代码迁移（WillowKoishi、HachimiYang）
- 加入 JUnit 5 与 Gson 测试依赖及 JUnit Platform 运行配置；增加 Sodium 0.8.13 嵌套模组包提取和客户端运行目录暂存任务，供开发运行配置加载（HachimiYang）
- 增加按代码域筛选 Java 编译的 `compileOnlyZones` 参数，并将 NeoForge access transformer 接入构建（HachimiYang）
- 将开发版本号从 0.11.2-nonomi-bata 更新为 0.11.4-nonomi-bata（HachimiYang）
- 将开发版本号从 0.11.4-nonomi-bata 更新为 1.0.0-hoshino-alpha（WillowKoishi）
- 为 25G 地板、车厢板及车棚增加 NeoForge GameTest，覆盖放置、方块状态、扳手操作、模型碰撞、存档及组装后交互（WillowKoishi）
- 为 25G 折页门、登车梯和两款车顶空调补充 NeoForge GameTest，覆盖放置、状态、碰撞与组装后交互（WillowKoishi）

---
### version 0.11.2-nonomi-bata d.1542
##### 2026.11.26

新增 / 修改美术资源:

- 新增 25G 客车整车 Blockbench 源模型及车棚、厢板、地板贴图（WillowKoishi）
- 补充 209P、CW-2、SW160、SW220K 转向架的源模型、OBJ/MTL 游戏模型与车轮资源，并整理至 `normal_speed_bogies_refresh/`；另添加椅子 22 源模型（WillowKoishi）

其他:

- 更新 README 英文项目标题与介绍，补充铁路系统、MTCS-200、CarriageFlow 及模组兼容性说明与配图（WillowKoishi）

---
### version 0.11.1-nonomi-bata d.1541
##### 2026.11.25

添加功能:

- 驾驶台乘坐时显示驾驶 HUD，提供游戏时间、运行目标、当前与目标速度、牵引或制动状态，并可按 Tab 切换显示（WillowKoishi）
- 可调式色灯信号机设置新增区段／连锁信号模式选项，并同步信号类型及相应状态提示（WillowKoishi）

修改机制:

- 驾驶 HUD 按目标类型显示车站、信号停车点或限速点；统一读取原生列车与快照列车的速度、限速和牵引／制动数据（WillowKoishi）
- 驾驶 HUD 使用拉丁字母与简体中文专用字体，按需加载字形并在字体不可用时回退到游戏字体（WillowKoishi）

新增 / 修改数据资源:

- 新增 Patchouli《和谐图鉴》手册入口及机车、女仆、其他、总览分类框架（WillowKoishi）

其他:

- 为 Create、Aeronautics 及其客户端运行配置拆分 Gradle source set，并添加客户端 Patchouli 依赖（WillowKoishi）

---
### version 0.11.0-nonomi-bata d.1539
##### 2026.11.23

添加方块（组）:

- 韶山 7D 车头及配套地板结构（WillowKoishi）
- 韶山 7D 机车地板、上部和下部车厢板（WillowKoishi）
- 韶山 7D 侧车棚、中间车棚和车门（WillowKoishi）

添加功能:

- 韶山 7D 车头内置詹氏车钩。组装后可操作钩头，钩舌随连挂状态更新（WillowKoishi）
- 韶山 7D 车头添加随降雨启停的双雨刷。组装车厢按挡风玻璃的世界位置判断降雨，雨停后雨刷完成当前周期再回位（WillowKoishi）
- 使用带颜料的刷子右键韶山 7D 车号区域，可在世界方块和组装车厢上编辑四位车号、铁路局及机务段，并可隐藏局段标记（WillowKoishi）
- 韶山 7D 根据车号在侧面铭牌和车身字样之间切换，车号编辑界面支持选择 I 端或 II 端，并在车头两侧显示端位标记（WillowKoishi）
- 韶山 7D 车门可右键开关。放置时可选择镜像方向，也可用和谐扳手切换整扇门的左右方向，组装后仍可操作（WillowKoishi）
- 韶山 7D 侧车棚可用带颜料的刷子切换外观，双手空手右键可切换左右方向，组装后仍可操作（WillowKoishi）
- 韶山 7D 中间车棚可用和谐扳手切换空车顶、两种设备、车顶通风窗和车顶线路。双手空手右键可切换左右方向，组装后仍可操作（WillowKoishi）
- 韶山 7D 地板可用和谐扳手在空车底与四种车底设备朝向之间切换，世界方块与组装车厢均可操作（WillowKoishi）

修改机制:

- 适配 P&W 受电弓在和谐车顶上的安装高度，同步调整模型、选取形状以及组装车辆上的接触网探测位置（WillowKoishi）
- 为旧韶山 7D 车辆快照补齐中间车棚的外观、镜像状态和地板设备状态，未设置的地板设备按空车底读取（WillowKoishi）

修改名称:

- 简体中文中将组号编辑标题调整为「列车组号」，根进度标题调整为「CRH和谐」（WillowKoishi）

新增 / 修改美术资源:

- 补充韶山 7D 车头、车门、车厢板、地板和车棚的源模型、拆件模型与贴图，并加入司机室空调、车顶线路、车底设备、车号及局段字样资源（AlpacaEgg、WillowKoishi）
- 更新车厢部件源模型 art_assets/wow.bbmodel（WillowKoishi）

其他:

- 将运行日志目录 logs/ 加入 Git 忽略规则（WillowKoishi）
- 将车窗流资源包配置文档标题中的「车窗流」改为「车厢流」（WillowKoishi）

---
### version 0.10.6-Shiroko-bata d.1537
##### 2026.11.21

添加方块（组）:

- 韶山 7D 前转向架（WillowKoishi）

添加功能:

- 手持标准轨距铁轨时，蹲下对空气右键可打开道砟材质设置。按住 Shift 点击物品栏中碰撞箱完整的方块即可选用，空手点击材质槽可恢复圆石（WillowKoishi）
- 道砟预设随标准轨距铁轨的物品堆叠保存和同步，悬停可查看当前材质。铺轨时自动将预设应用到新铺设的标准轨道和曲线（WillowKoishi）
- 车窗流顶部车厢条支持按住左键拖动换车。拖动时同步更新主预览，松开时选定车厢，短距离往返拖动时减少焦点跳动（WillowKoishi）
- 车窗流主预览支持从车体上开始拖动，短按松开仍可打开部件选单。镜头松手后可继续惯性滑动，越过预览阈值时切换至相邻车厢（WillowKoishi）
- 韶山 7D 前转向架接入机车转向架样式及 Simurail 的机车转向架分类，添加双轴几何与对应的车辆运行参数（WillowKoishi）
- 韶山 7D 前转向架添加车轮转动和牵引杆随动。牵引杆在构架端转动，并沿车体导向件滑动，保持杆件长度（WillowKoishi）

修改机制:

- 车窗流切换车厢时从当前镜头位置平滑过渡，逐步改变车厢高亮与外壳显示，并按镜头偏移更新可见车厢范围（WillowKoishi）
- 物理车钩接入 Simurail 0.1.4 的可连挂判定和伙伴查询接口，校验双方的连挂关系，并同步更新 CRH1A 内风挡的物理连挂渲染（WillowKoishi）
- 明确创造物品栏中主分类、动车组、普速客车、机车与餐饮分类的排列关系，调整普速客车及餐饮分类的图标来源（WillowKoishi）

修复问题:

- 修正道砟材质同步后的客户端渲染刷新，在读取新材质后更新直轨模型和曲线道床缓存（WillowKoishi）

修改名称:

- 简体中文中将 CRH2A「头车」改称「车头」，将转向架分类「动车转向架」及「蒸汽转向架」分别改称「动车/拖车转向架」和「蒸汽机车转向架」（WillowKoishi）
- 简体中文中将「通用自动车钩」改称「通用詹氏车钩」（WillowKoishi）

新增 / 修改美术资源:

- 补充韶山 7D 整车、前转向架及中间转向架的源模型和配套贴图。中间转向架本阶段为美术资源（AlpacaEgg、WillowKoishi）
- 将 AlpacaEgg 早期制作的车轮源模型重新纳入韶山 7D 素材目录（WillowKoishi, AlpacaEgg）

移除内容:

- 移除已不存在的接触网实体（`catenary_base`、`small_catenary_base`）、接触网连接操作以及部分闸机提示等遗留简体中文翻译条目（WillowKoishi）

其他:

- 将 Simurail 依赖版本更新为 0.1.4+mc1.21.1，可选兼容范围调整为 0.1.4（含）至 0.2（不含）（WillowKoishi）
- 在车型编号牌的简体中文界面标明十六进制颜色以 0x 开头（WillowKoishi）

---

### version 0.10.5-Shiroko-bata d.1535
##### 2026.11.19

修改机制:

- CRH1A 客室门及 CRH2A 客室门（含宽体门）的开关动画统一为 100 游戏刻（正常刻速下为 5 秒），世界方块与组装车厢按相同步长更新（WillowKoishi）

修复问题:

- 修正 CRH1A 塞拉门的开启轨迹，门扇先向外移出，再沿车身滑动，同步调整模型渲染范围（WillowKoishi）
- 在区块加载或相邻方块变化时检查旧 CRH1A 客室门，自动补回缺失的成员方块或修复失效的归属，保留原门和占位的其他方块（WillowKoishi）
- 修正旋转 CRH1A 客室门结构时成员方块指向门主体的偏移（WillowKoishi）

新增 / 修改美术资源:

- 添加含信号箱、信号灯及控制器的信号设备源模型（hexieautusimuroute.bbmodel）（WillowKoishi）
- 添加含 25G 地板分组的车厢部件源模型（wow.bbmodel）（WillowKoishi）

其他:

- 将 macOS 的 .DS_Store 文件加入 Git 忽略规则（WillowKoishi）

---
### version 0.10.4-Shiroko-bata d.1532
##### 2026.11.16

添加方块（组）:

- CRH1A 客室门（WillowKoishi）
- CRH1A 端面，包含地板、半永久车钩及内风挡（WillowKoishi）

添加功能:

- CRH1A 客室门添加塞拉开关动画及左右侧变体，分别处理固定门框、移动门扇与开关状态下的选取和碰撞（WillowKoishi）
- CRH1A 客室门任一组成方块收到红石信号时，同步整组门的供电与开关状态，并播放对应声音（WillowKoishi）
- 组装后的 CRH1A 客室门按游戏刻保存及更新动画进度，重建显示后恢复当前姿态，完全开启时更新通行碰撞（WillowKoishi）
- CRH1A 端面接入半永久车钩连挂与内风挡变形，风挡随相邻车厢的相对位置和姿态调整（WillowKoishi）
- CRH1A 端面接入 Simurail / Sable 物理车钩与风挡渲染，使用两侧车体的插值姿态计算连接关系（WillowKoishi）

修改机制:

- 完善 CRH1A 客室门的多方块蓝图放置、成员方块交互与组装后选取，校验伸出门扇的交互距离及遮挡（WillowKoishi）
- 为 CRH1A 端面补充独立的玩家碰撞外壳及渲染范围，适配世界及组装车厢中的显示（WillowKoishi）

修复问题:

- 修正 CRH1A、CRH2A 无窗 / 小窗 / 宽窗面板及 CRH2A 加厚无窗面板的物品栏预览朝向与位置（WillowKoishi）
- 调整 CRH1A、CRH2A 头车和驾驶台，以及 CRH2A 驾驶座的物品栏图标缩放与偏移（WillowKoishi）
- 调整 CRH1A、CRH2A 端面与裙板、CRH2A 自动车钩及沙库车钩的物品栏显示位置与比例（WillowKoishi）

新增 / 修改美术资源:

- 补充 CRH1A 客室门、端面、半永久车钩与内风挡的源模型、拆件模型、材质及贴图（WillowKoishi）
- 为 CRH1A 客室门，以及 CRH2A 客室门、宽体客室门和司机室门补充物品栏专用显示配置，调整预览角度、缩放与偏移（WillowKoishi）
- 为 CRH1A、CRH2A 端面物品补充左右手的第一、第三人称显示配置，调整持握角度、缩放与偏移（WillowKoishi）
- 添加动车组停车位置标识牌及另一组铁路标识牌的整体源模型；本阶段为美术资源（Lacus-Mort1s）

移除内容:

- 清理未采用的车轮源模型、配套贴图及车顶设备源模型（`art_assets/train_collection/` 下的 `wheel.png`、`！？wheelwheel？！.bbmodel` 及 `车顶设备.bbmodel`）（AlpacaEgg）

其他:

- 添加 CEE 通用兼容代码的专用服务器侧引用检查，并接入 check 及 jar 任务，防止通用逻辑引用客户端渲染类（WillowKoishi）

---
### version 0.10.2-Shiroko-bata d.1531
##### 2026.11.15

添加方块（组）:

- CRH1A 宽窗面板（WillowKoishi）
- CRH1A 无窗面板、小窗面板（FlycatFeimao）
- CRH1A 地板、裙板（WillowKoishi）
- CRH1A 中部车顶、侧车顶（WillowKoishi）
- CRH1A 驾驶控制台（WillowKoishi）
- CRH1A 头车，包含整体外壳及配套承重地板（WillowKoishi）
- 沙库车钩（Scharfenberg）（WillowKoishi）

添加功能:

- 使用机械动力扳手右键普通和谐转向架顶部，打开转向架选择界面，支持分类、分页、模型预览及有效轴距、轨道类型显示（HachimiYang）
- CRH1A 地板支持使用和谐扳手分别切换左右两侧的转向架裙板，支持世界方块及组装车厢上的操作（WillowKoishi）
- CRH1A 宽窗面板接入车身文字、CRH 标识及电子显示附件交互，并调整标识的贴合深度与高度（WillowKoishi）
- CRH1A 驾驶台添加单手柄控制，支持目标速度递增 / 递减、前进驱动位、常用制动及紧急制动，速度调整位松开后回到驱动位（WillowKoishi）
- CRH1A 详细驾驶模式支持 W / S 操作手柄、R 切换行车方向，也可直接操作控制台；换向须停车且手柄处于空挡或制动位（WillowKoishi）
- CRH1A 头车添加整流罩开合与沙库车钩伸缩动画，关闭整流罩时先解除连挂并收回车钩（WillowKoishi）
- 既有驾驶台物品放置时同时安装配套驾驶座，放置前检查两处空间及权限，安装后保留为独立方块（HachimiYang）
- 同一编组内的驾驶台同步牵引、制动及换向请求，按驾驶台朝向换算行车方向，仅同步本次操作改变的控制项（HachimiYang）
- 同一编组的驾驶台共享时刻表及执行进度，支持同步暂停、恢复和更换，并区分共享副本与实际时刻表物品（HachimiYang）
- 连挂后存在多份不同的时刻表时保留各表、暂停自动执行并显示提示，解决冲突后恢复共享执行（HachimiYang）

修改机制:

- 转向架选择由服务端校验操作权限及轨道适配性，切换样式时保留原有转向架数据与调节设置；选择界面可在未安装 Simurail 时使用（HachimiYang）
- 调整多驾驶台控制仲裁，由最近操作的已启用驾驶台提供运行模式及牵引输入，各驾驶台的制动请求取最大值（HachimiYang）
- 完成机械连挂后统一将相连编组的牵引归零、换向回中并保留制动状态，避免沿用连挂前的牵引请求（HachimiYang）
- 为 CRH1A 中部车顶适配沿车辆朝向连续放置的规则（WillowKoishi）
- 优化 CRH2A 头车及端面外壳碰撞查询，缓存地板形状并跳过不含车体部件的区块分段，避免碰撞查询加载缺失区块（FlycatFeimao）
- 普通世界中的车体面板改用地形分段网格渲染，减少首次放置时在渲染线程创建 Flywheel 平滑光照及透明渲染程序的开销（FlycatFeimao）
- 分离 CEE 受电弓的通用移动逻辑与客户端渲染适配，修正组装状态下底座渲染使用的空间变换（HachimiYang）

修复问题:

- 修正 Sable 子世界中驾驶位的世界坐标锚点及第三人称视角插值，保留座垫偏移并减少远端存储坐标带来的精度误差（HachimiYang）
- 修正曲线道床与 RailX 柔性轨道、坡道端点的衔接，并在远端区块未加载时保留上次识别的端点类型（HachimiYang）
- 完善车辆快照归属恢复及列车删除时的数据交接，快照暂不可用时保留原生车厢载荷，避免恢复错误车厢或残留已删除的编组成员（HachimiYang）

新增 / 修改美术资源:

- 补充 CRH1A 面板、地板、裙板、车顶、驾驶台、头车及沙库车钩的源模型、游戏模型、材质与贴图（WillowKoishi, FlycatFeimao）
- 补充 DF11G 重制头车模型与贴图、HXD3D 重制源模型，并调整 CRH2A 适配版头车及 CW-2 转向架模板源模型；本阶段为美术资源（WillowKoishi）

移除内容:

- 清理 `art_assets/CRH1/` 目录下临时遗留的说明文档 `README.md` 与面板导出脚本 `export_panels.py`（FlycatFeimao、WillowKoishi）

其他:

- 将 CEE 可选依赖的版本范围由固定 1.21.1-1.1.4 调整为 1.21.1-1.1.2 及以上（HachimiYang）
- 补充转向架选择界面所用 Simurail 代码及资源的 MIT 许可与第三方声明（HachimiYang）

---
### version 0.10.1-Shiroko-bata d.1531
##### 2026.11.15

添加方块（组）:

- CRH1A 动车转向架（WillowKoishi）
- CRH1A 拖车转向架（WillowKoishi）

添加功能:

- 新转向架加入现有动车组样式选择及 Simurail 动车组分类，并接入对应几何与车辆运行参数（WillowKoishi）
- 为 CRH1A 转向架添加空气弹簧、牵引杆、抗蛇行及垂向减振器、抗侧滚连杆等部件的随动渲染（WillowKoishi）
- CRH1A 转向架支持普通渲染、Flywheel 实例化及反向设置（WillowKoishi）

修改机制:

- 调整空气弹簧的随动方式，按车体连接点位移平移，保持相对架体的朝向和尺寸（WillowKoishi）
- 扩展减振器活塞与套筒的轴向伸缩计算，保持连接位置及原有重叠关系（WillowKoishi）

修复问题:

- 修复 Sodium 丢弃透明四边形后顶点缓冲索引未重置的问题（WillowKoishi）

新增 / 修改美术资源:

- 补充 CRH1A 动车、拖车转向架源模型、游戏拆件模型、材质与贴图（WillowKoishi）
- 补充 CRH1 头车制作过程的延时图像资源；本阶段为制作素材（WillowKoishi）
- 添加车顶设备源模型；本阶段为美术资源（AlpacaEgg）

- 添加 CRH1A 头车总成源模型；本阶段为美术资源（WillowKoishi）
- 补充 CRH1A 裙板、地板、宽窗 / 小窗 / 无窗面板、车顶及驾驶台、头车贴图（WillowKoishi）

其他:

- 添加 CRH1A 转向架拆件导出、校验脚本及接入说明文档（WillowKoishi）
- 将界面切换提示中的“车窗流”调整为“车厢流”（WillowKoishi）

---
### version 0.9.6-Plana-bata d.1529
##### 2026.11.13

添加功能:

- 接入 CEE（Create: Electro Energetics）可选兼容，使本模组受电弓参与接触网检测并同步升降状态（misaka10843）
- 快照车厢同步 CEE 受电弓、电机标记与电力列车音效配置（misaka10843）
- CEE 电机车厢在接触网电压满足要求时获得外部供电功率倍率，可通过 linePowerMultiplier 配置，默认 1.5（misaka10843）
- CEE 受电弓按和谐车顶的实际高度贴合安装，同步调整静态及组装状态下的模型、选取框与电气接触点（misaka10843）

修改机制:

- 添加可供其他兼容集成注册的外部牵引供电来源接口（misaka10843）
- 将外部供电运行状态统一为供电车厢集合与功率倍率，替换原有运行回调（misaka10843）

修复问题:

- 统一滑动门、折叠门在组装及拆解时的模型可见性；拆解时按开关状态恢复可见性并清除供电标记（WillowKoishi）
- 修正车厢运动部件无方块实体时的空 NBT 处理，兼容旧运行数据中的空方块实体标签（WillowKoishi）
- 修复 CEE 受电弓在车厢尚未绑定完成时执行移动逻辑导致的报错（misaka10843）
- 车辆重定位恢复补充越界异常处理，在目标轨道暂不可用时保留原保存状态（misaka10843）

新增 / 修改美术资源:

- 添加三角形、圆形、菱形及长方形铁路标识牌源模型；本阶段为美术资源（Lacus-Mort1s）
- 添加车轮源模型及配套 wheel.png 贴图；本阶段为美术资源（AlpacaEgg）
- 添加“椎名锘”角色图片素材（AlpacaEgg）
- 添加“桐铁”Logo 图片素材（AlpacaEgg）

其他:

- 在航空学测试运行配置中加入 Copycats+ 3.0.11 依赖（WillowKoishi）
- 补充 CEE 可选依赖声明与编译依赖，并支持通过 withCee 开发配置加载运行依赖（misaka10843）

---
### version 0.9.5-Plana-bata d.1527
##### 2026.11.11

添加功能:

- 为和谐扳手添加操作说明，并在可编辑的客室门、端面、车顶及车厢号屏上提示使用和谐扳手编辑（HachimiYang, WillowKoishi）
- 为 CRH2A 头车、驾驶台、座椅、电子水牌、车厢号屏、CRH 标识及调车信号机补充本地化说明与操作指引（WillowKoishi）
- 物品说明统一在悬停时展示，并使用机械动力的自动换行、配色与重点高亮（WillowKoishi）

修改机制:

- 和谐扳手添加主手攻击伤害与攻击速度属性（WillowKoishi）

修复问题:

- 修正车辆快照对方块实体的校验，允许门上半部等实际没有方块实体的状态被正常捕获（WillowKoishi）
- 修正 25 系列及刷绿车厢速度标文字在上沿半砖上的垂直对齐（WillowKoishi）

新增 / 修改美术资源:

- 更新和谐扳手的源模型、OBJ 游戏模型、材质及物品贴图（WillowKoishi）
- 修正 25T 裙板及左右侧裙板模型的垂直位置（WillowKoishi）
- 调整 25G、CR200J 直排厕所模型，并更新 CR200J 对应贴图（WillowKoishi）
- 调整车厢半砖模型（WillowKoishi）
- 添加“奋进”铁道少女角色图片素材（AlpacaEgg）


其他:

- 更新开发版本号至 0.9.5-Plana-bata；本次提交仅修改版本配置（HachimiYang）

---
### version 0.9.4-Plana-bata d.1526
##### 2026.11.10

添加方块（组）:

- CRH2A 物理化鱼头，用于 Simurail / Sable 物理化车辆（HachimiYang）

添加功能:

- 非统型 CRH2A 驾驶台详细驾驶模式添加键盘操作：W / S 调整换向，A / D 增减牵引功率，分号 / 单引号减小或增加制动力（HachimiYang）
- 驾驶台手柄支持长按按键逐档调整，同时按下相反方向按键时停止步进，并显示按键与当前档位提示（HachimiYang）
- Simulated 及 Sable 普通组装自动包含完整的物理化头车；结构损坏或未完全加载时阻止组装（HachimiYang）
- 既有车钩接入 Simurail 物理连挂与约束，支持红石信号及手动解钩控制（HachimiYang）
- 物理化头车的转向架控制块接入 ComputerCraft 外围设备接口，安装对应模组时启用（HachimiYang）
- 车窗流预览区域支持在空白处按住鼠标左键拖拽平移，并按当前视角沿可见轨道方向移动（WillowKoishi）
- 预制蓝图支持配置独立图标及车型名称，取出到物品栏后保留图标数据（WillowKoishi）

修改机制:

- 将普通 CRH2A 头车的内置转向架设置归入头车数据，并迁移旧头车挂载 DT206 的蓝图及车辆快照（HachimiYang）
- 拆分机车与蒸汽转向架样式分类，兼容旧 DF11G、前进型及反向样式的存档数据（HachimiYang）
- 整理转向架、轨道的公共注册与渲染接口，调整 Create、RailX 及 Simurail 的适配实现（HachimiYang）
- 统一操作部件声明的键盘、鼠标与滚轮输入，完善世界、Create 载具及 Sable 子世界中的驾驶台接管与退出（HachimiYang）
- 调整物理化头车侧面放置及朝向变化时的结构定位，保留控制块设置（HachimiYang）
- 补充 Sable 子世界中渲染特效的空间变换与实例共享（HachimiYang）

修复问题:

- 修复物理车钩清理时触发未加载或正在卸载区块的重新加载，导致保存世界卡住的问题（HachimiYang）
- 修正 25B、25G、25K、25T、25Z 预制蓝图内容，以及车窗流中转向架、车门、地板、座椅等部件分组（WillowKoishi）
- 修正文本编辑界面的输入焦点处理，避免界面输入触发游戏或容器快捷操作（HachimiYang）
- 修正 Iris 下电子水牌文字与玻璃的绘制顺序（HachimiYang）

新增 / 修改美术资源:

- 添加 25B、25G、25K、25T、25Z 蓝图图标，并调整 25K 车厢内外预览结构（WillowKoishi）

移除内容:

- 整理转向架与轨道公共接口后，移除旧版 SPI 后端加载器及服务配置文件（`BogeyBackend`、`BogeyBackendLoader`、`BogeyAnimationBackend`、`RailwayBackend`、`RailwayBackendLoader` 及 `META-INF/services/` 对应配置）（HachimiYang）
- 迁移车窗流配置文档时移除旧路径文档 `docs/carriage-browser-example.md`（HachimiYang）

其他:

- 整理 Gradle 构建配置，补充 Simulated、Sable Companion 及 ComputerCraft 等兼容模块的编译依赖（HachimiYang）
- 迁移并更新车窗流（Carriage Flow）资源包配置文档（HachimiYang）


---
### version 0.9.3-Plana-bata d.1525
##### 2026.11.9

修改名称:

- “和谐号标识”更名为“CRH 标识”，同步动车组分类图标、创造物品栏及相关工具引用（WillowKoishi）

新增 / 修改美术资源:

- 添加 CRH 标识的物品图标及配套贴图（WillowKoishi）

移除内容:

- 随「和谐号标识」更名为「CRH 标识」，移除旧版 `HarmonyLogoItem` 类及 `item.hexie.harmony_logo` 语言键（WillowKoishi）

其他:

- 添加文言文语言文件（lzh）（WillowKoishi）

---
### version 0.9.0-Plana-bata d.1524
##### 2026.11.8

添加方块（组）:

- 通用自动车钩（詹氏车钩）（HachimiYang, WillowKoishi）
- CRH2A 电子水牌（HachimiYang, WillowKoishi）
- CRH2A 车厢号显示屏（HachimiYang, WillowKoishi）

添加物品:

- CRH2 救援车钩转接器，可用于 CRH2 自动车钩与标准詹氏车钩之间的转换（HachimiYang, WillowKoishi）

添加功能:

- CRH2A 端面支持原版、倾斜式连接器、水平带线及水平不带线四种样式，使用和谐扳手切换（HachimiYang, WillowKoishi）
- 相容端面连挂后显示车间电缆，并随两节车厢的相对位置与姿态变形（HachimiYang, WillowKoishi）
- 补充 CRH2A 中部车顶的平顶、天线及带线缆变体（HachimiYang, WillowKoishi）
- 电子水牌与车厢号屏可作为附件安装到车厢板上，并调整显示位置（HachimiYang）
- 电子水牌读取当前列车名称 / 车次，以及启用驾驶台运行图中的始发、终到信息（HachimiYang）
- 使用和谐扳手编辑车厢号屏，支持 1–2 位数字、保留前导零及留空清屏（HachimiYang）
- 通用自动车钩及救援转接器添加钩舌状态、开合动画与连挂状态联动（HachimiYang）
- 支持在车窗流中取用车型配置提供的预制蓝图，蓝图随物品携带结构数据（HachimiYang）
- 接入机械动力剪贴板，按选中的文字、车身标记及标志复制粘贴（HachimiYang）
- 白刷子改为只移除点击到的附件，分别处理文本、标志、电子屏及车身标记（HachimiYang）
- 完善运行中车厢上文字贴纸、车号及标牌的编辑与数据提交（HachimiYang）

修改机制:

- 为 CW-2、209P、SW160、SW220K、DT206、SKTB-200 补充摇枕、空气弹簧或连杆等部件的随动渲染（HachimiYang）
- 适配 Create 与 Simurail 的转向架悬挂姿态，并处理反转及地板高度调整后的模型关系（HachimiYang）
- 统一驾驶台、车门、车钩等操作部件在世界、组装载具及 Sable 子世界中的表面选取与交互（HachimiYang）
- 地板调节工具注册名由 floor_switcher 改为 harmony_wrench，保留旧 ID 别名以兼容已有物品（HachimiYang）
- 整理乘客上下车、跨维度、区块加载及远端玩家位置插值，调整车厢运动中的地形碰撞与同步（HachimiYang）

修复问题:

- 修正道岔前方已缓存路线的重新选择，使手动转向与导航能在进入分岔前更新路线（HachimiYang）
- 修正列车脱轨或脱离轨道后的导航、信号预留及驾驶台运行图执行状态清理（HachimiYang）
- 修正标牌编辑界面的提交时序，以及组装车厢上编辑目标的定位与同步（HachimiYang）

新增 / 修改美术资源:

- 补充通用自动车钩、救援转接器、电子水牌、车厢号屏及端面变体的游戏模型与材质（HachimiYang, WillowKoishi）
- 更新 25B、25G、25K、25T、25Z 车厢的内外预览车模，并调整车厢前后间距（WillowKoishi, AlpacaEgg）
- 提亮老式站牌表面，修复模型中的纹理冲突；本次提交为美术源模型调整（AlpacaEgg）

移除内容:

- 移除旧版客户端覆层框架及转向架检查覆层（`BaseOverlay`、`BogeyCheckOverlay`、`HexieOverlay`、`OverlayManager`）（HachimiYang）
- 统一表面选取与交互后，移除旧版车门／车钩独立选取类与 Mixin（`CouplerInteractionPicking`、`DoorInteractionPicking`、`ShiftedCouplerInteraction`、`MixinDoorPicking`）及旧车厢位置校正数据包 `CarriagePositionCorrectionPacket`（HachimiYang）

---
### version 0.4.14-A.R.O.N.A. d.1523
##### 2026.11.7

添加方块（组）:

- 实装 SKTB-200 转向架，接入转向架样式切换、渲染与 Simurail 兼容（HachimiYang, WillowKoishi）

添加物品:

- 车厢板文本贴纸（HachimiYang）

添加功能:

- 文本贴纸支持编辑内容、字号、水平 / 垂直偏移、字体及字距，并提供编辑预览（HachimiYang）
- 和谐扳手支持调整 CRH2A 客室门的移动方向（HachimiYang）
- 和谐扳手添加转向架反转模式（HachimiYang）
- 完善行车 / 调车模式切换，切换前检查功率手柄零位及换向器切出位（HachimiYang）
- 简易驾驶模式显示速度、牵引及转向提示 HUD（HachimiYang）
- 补充 CTCS2 DMI 软键标签，整理驾驶台手柄、按钮及键盘操作的映射（HachimiYang）

修改机制:

- 拆分驾驶台控制面板、操作状态与列车控制请求，统一驾驶台接口及手柄档位恢复（HachimiYang）
- 调整多驾驶台控制仲裁，汇总各驾驶台的制动请求并限制冲突的牵引输入（HachimiYang）
- 调整曲线道床纹理与渲染路径，接入 Iris 的 PBR 法线、高光贴图（HachimiYang）

修复问题:

- 修正轨面采样、曲线轨道模型及转向架对齐关系（HachimiYang）
- 修正驾驶位视角、上下车位置及车内行走同步（HachimiYang）
- 调整组装车厢的门体、透明部件及旧式车厢部件的渲染与选取（HachimiYang）

新增 / 修改美术资源:

- 添加 CRH2A 带线缆车顶及 7 号车厢 FM 天线模型与贴图（WillowKoishi）
- 补充 CRH2A 端面连接器、电缆及电子显示牌素材，修正连接器贴图（WillowKoishi）
- 添加并调整通用詹氏车钩、CRH2 救援车钩模型及贴图；本阶段为美术资源（WillowKoishi）

移除内容:

- 移除旧版曲线道床 Flywheel 实例化渲染与自定义着色器（`CurveBedInstance`、`CurveBedShader` 及 `curve_bed` 系列着色器文件）（HachimiYang）
- 重构驾驶台控制接口时，移除旧版 CRH2 驾驶台拖拽与测试驾驶台客户端实现（`Crh2CabPresentation`、`Crh2CabSliderTrack`、`Crh2CabDrag`、`TestCabClient`、`DrivingConsoleCamera`）及对应数据包（`Crh2CabHandlePacket`、`TestCabActionPacket`）（HachimiYang）

---
### version 0.4.13-A.R.O.N.A. d.1521
##### 2026.11.5

添加方块（组）:
- CRH2A 宽体客室门（HachimiYang, WillowKoishi）
- CRH2A 自动车钩（HachimiYang, WillowKoishi）
- CRH2A 非统型驾驶台（未完成）（HachimiYang, WillowKoishi, AlpacaEgg）
- CRH2A 驾驶室座椅（HachimiYang, WillowKoishi）

添加功能:
- 非统型驾驶台的牵引、制动、换向手柄交互，添加档位提示及手柄动画（开发中）（HachimiYang）
- 添加动车组创造物品分类（HachimiYang）
- 自动车钩的防护罩开合及模型表面交互（HachimiYang）
- 完善带天线车顶的变体切换（HachimiYang）

修改机制:
- 统一车辆部件的多方块放置、选取与拆除，添加旧部件布局迁移（HachimiYang）
- 完善 RailX 轨道适配，处理轨道网络、轨面高度、选取框及道床渲染（HachimiYang）
- 调整自动驾驶、进站停车与发车逻辑，完善运行图进度保存及恢复（HachimiYang）
- 整理驾驶台控制接口，调整简易键盘控制、制动限制与 DMI 显示的数据衔接（HachimiYang）
- 优化道砟及无砟轨道曲线道床的批量渲染、实例化渲染与光照采样（HachimiYang）

修复问题:
- 修复 CRH2A 头车无法放置的问题（WillowKoishi）
- 修正重构后的驾驶台控制、座位同步及车门、车钩交互行为（HachimiYang）

新增 / 修改美术资源:
- 高柱三显信号机的低模、高模及配套贴图，本阶段为美术资源（AlpacaEgg）
- CRH2A 驾驶台、操纵手柄、司机座椅模型及贴图（WillowKoishi, AlpacaEgg）
- 优化 CRH2A 头车模型，补充带天线车顶变种（WillowKoishi）
- SKTB-200 拖车转向架及拖车轮模型，本阶段为美术资源（WillowKoishi）
- 修正 DT206 转向架、CRH2A 头车侧面及前窗贴图（WillowKoishi）

移除内容:

- 移除 `art_assets/CRH2A/bogey/dt206/` 目录下的冗余贴图 `dt206_frame.png`（WillowKoishi）

其他:
- 完善构建产物中的项目、字体、第三方及美术许可声明（HachimiYang）
- 构建时同时生成代码源码包和对应的美术源码包（HachimiYang）

---
### version 0.4.12-A.R.O.N.A. d.1520
##### 2026.11.4

添加方块（组）:
- CRH2A 客室门（HachimiYang, WillowKoishi）
- CRH2A 司机室门（HachimiYang, WillowKoishi）
- CRH2A 端面（HachimiYang, WillowKoishi）

添加功能:
- 编辑 CRH2A 头车车号及车身标记（HachimiYang）
- 添加车号、车身标记编辑界面，适配刷子工具（HachimiYang）
- 在 CRH2A 车身厢板上粘贴“和谐号”标志（HachimiYang）
- 添加车门的模型表面选取及组装后交互（HachimiYang）

修改机制:
- 调整 CRH2A 端面、车门的模型拆分与渲染（HachimiYang, WillowKoishi）
- 继续调整组装车厢的静态模型、动态部件及透明渲染（HachimiYang）

新增 / 修改美术资源:
- CRH2A 端面、车钩、客室门、宽体门及门框模型（WillowKoishi）
- 调整 CRH2A 车身通风部分、车门及端面贴图，补充路徽资源（WillowKoishi）
- 蒸汽机车五室汽笛模型（AlpacaEgg）
- 前进型、KD6487 号、8620 型 58654 号、D51200 号及 HXD3C 型机车汽笛 / 风笛资源，本阶段为美术资源（AlpacaEgg）
- 整理部分装饰类美术资源的名称与目录（AlpacaEgg）

---
### version 0.4.11-A.R.O.N.A. d.1518
##### 2026.11.2

添加方块（组）:
- CRH2A 非统型头车（HachimiYang, WillowKoishi）
- CRH2A 无窗厢板、加厚无窗厢板、小窗及宽窗厢板（HachimiYang, WillowKoishi）
- CRH2A 车顶、侧车顶、裙板及地板部件（HachimiYang, WillowKoishi）
- CRH2A 驾驶座、驾驶台及测试驾驶台（HachimiYang, WillowKoishi）
- DT206 转向架（HachimiYang, WillowKoishi）
- 可编辑的老式站牌（HachimiYang, AlpacaEgg）

添加物品:
- 地板高度 / 转向架位置调节工具（HachimiYang）
- 车钩转换装置（HachimiYang）

添加功能:
- 添加 CTCS2-200H 样式的 DMI 显示，接入速度、目标距离、限速及线路规划信息（HachimiYang）
- 添加驾驶台手动 / 自动控制、紧急制动、停放制动及缓解逻辑（HachimiYang）
- 调整列控目标、信号显示与运行图衔接（HachimiYang）
- 支持调整车辆地板高度及转向架纵向位置（HachimiYang）
- 支持用方块材质更换标准轨道道砟，适配直线及曲线轨道（HachimiYang）
- 站牌可编辑站名、拼音、前后站信息，并切换字体（HachimiYang）
- 更新车厢编号、区间牌及速度标的字体渲染，支持通过资源包配置字体（HachimiYang）

修改机制:
- 重构车辆组装、车体运动、转向架、车钩及车辆间约束计算（HachimiYang）
- 进一步分离车辆逻辑与渲染，优化轨道几何及运动计算（HachimiYang）
- 适配“汽鸣”车钩（HachimiYang）
- 抬高轨道并调整转向架、轨道覆盖层及预览的高度（HachimiYang）
- 调整乘客在组装车厢上的移动、座位乘坐与下车定位（HachimiYang）
- 优化 CRH2A 静态车体和动态部件渲染（HachimiYang）

修复问题:
- 修复可动方块控制器界面崩溃及物品栏同步问题（WillowKoishi）
- 修复组装车厢透明渲染，以及车门透视后方方块的问题（WillowKoishi, HachimiYang）
- 修正信号机右键长按行为（WillowKoishi）
- 恢复 25Z 车厢预览比例（WillowKoishi）
- 调整车窗流的视图边界、模型加载与资源重载（HachimiYang）

新增 / 修改美术资源:
- CRH2A 非统型转向架，以及头车窗户、侧板、内饰、车顶、底盘、驾驶台模型及贴图（WillowKoishi）
- 拆分 CRH2A 头车模型，修正 UV 与排障器（WillowKoishi）
- 国铁样式道口信号机、老式站牌及 CRH 停车位置标识资源（AlpacaEgg）
- 国铁 G 型客车空调发电车车顶装饰、四类车顶通风口，以及 25G、25K 行李车上厢板资源（AlpacaEgg）

移除内容:

- 移除 8 个既有方块及其代码、模型、贴图、战利品表与相关配方：单臂受电弓（`ss8_pantograph`）、月台（`platform_line_block`）、禁止双弓标志牌（`no_double_pantograph`）、断标志牌（`switch_off_sign`）、合标志牌（`switch_on_sign`）、直盲道（`tactile_paving_straight`）、点盲道（`tactile_paving_pin`）与日光灯（`flourescent_light`），同步移除混凝土及盲道、断合标转换配方（WillowKoishi）
- 移除 3 个既有物品及其完整交互与界面系统：一些钉子（`pins`）、可动方块控制器（`animatable_block_controller`）与自动控制联轴器（`automatic_control_coupling`），一并删除对应的遥控交互框架、GUI 界面、容器菜单、物品栏同步包及配方（WillowKoishi）
- 清理开发过渡期的验证车钩（`test_coupler`）与旧车钩转换器（`coupler_adapter`）模型与战利品表、旧前进型转向架顶盖模型 `qj_top.json`、旧转向架几何配置 `bogey_models.json` 与 `HexieBogeyGeometries`、废弃的 `MixinCurvedBallastInteraction` 及旧版 `CRH2HeadRenderer`（HachimiYang）
- 移除 `sign_fonts/` 目录下的重复字体许可文本文件及误置于转向架目录的 `crh2a_head.bbmodel`，并清理迁移前旧路径的国铁地面站牌与道口信号源模型（WillowKoishi、AlpacaEgg）

其他:
- 更新项目介绍，说明跨越 0.3.9n 资源来源及 Create / Simurail 兼容关系（WillowKoishi）
- 补充美术资源的 GPL-3.0-only 许可及适用范围说明（WillowKoishi）

---
### version 0.4.10-A.R.O.N.A. d.1513
##### 2026.10.28

添加功能:
- 添加创造物品栏中的车窗流（HachimiYang）
- 支持切换车型、浏览车厢内外部及选取对应部件（HachimiYang）
- 点击部件可打开分组物品弹窗，选取同组变体（HachimiYang）
- 支持在车厢预览与原物品菜单之间切换（HachimiYang）
- 支持通过资源包配置车型、预览结构、部件分组及目标创造标签页（HachimiYang）

修改机制:
- 完善车厢切换动画、视图平移、缩放与部件选取（HachimiYang）
- 调整取物弹窗分页及边界，保存不同标签页的浏览状态（HachimiYang）
- 优化车厢预览的资源加载及重载（HachimiYang）

其他:
- 添加车窗流资源包配置示例（HachimiYang）

---
### version 0.4.9-A.R.O.N.A. d.1512
##### 2026.10.27

添加功能:
- 添加可调整朝向的信号机（HachimiYang）
- 支持按世界方向或轨道方向对齐信号机，并通过扳手旋转（HachimiYang）
- 完善曲线轨道上的信号机绑定（HachimiYang）

修改机制:
- 微调 Simurail 物理化转向架参数（WillowKoishi）
- 整理转向架、轨道及信号机注册与模型生成（WillowKoishi）

修复问题:
- 修复修改车厢号码牌导致玩家被踢出的问题（FlycatFeimao）

移除内容:

- 清理旧版轨道组装覆盖贴图（`track_assembly_overlay.png`／`.xcf`）、标准轨方块状态生成器 `StandardTrackBlockStateGenerator`、旧构建转换器 `BuilderTransformers` 及旧标签注册类 `TagsInit`（WillowKoishi）

其他:
- 添加航空学兼容测试使用的客户端运行配置（WillowKoishi）
- 添加持续集成构建配置（WillowKoishi）
- 补充第三方版权声明（HachimiYang）

---
### version 0.4.8-A.R.O.N.A. d.1511
##### 2026.10.26

添加功能:
- 接入 Simurail 转向架兼容（HachimiYang）

修改机制:
- 整理车厢、车门、座椅、标牌等方块的公共逻辑（WillowKoishi）
- 调整方块实体数据保存、交互及渲染实现（WillowKoishi）

修复问题:
- 修复前进型转向架连杆动画（HachimiYang）
- 修复信号机贴图透视问题（WillowKoishi）

移除内容:

- 清理未使用的字体样式工具 `HexieFontStyle`、蓝图物品工具 `SchematicItemUtil` 及配置事件类 `ConfigEvents`（WillowKoishi）

其他:
- 添加并固定 Simurail、Aeronautics 及 Sable 的开发依赖（WillowKoishi）

---
### version 0.4.7-A.R.O.N.A. d.1510
##### 2026.10.25

修复问题:
- 修复国铁过票闸机的渲染及崩溃问题（WillowKoishi）
- 修复信号机朝西放置时的朝向问题（WillowKoishi）
- 修复轨道重复绑定及放置交互问题（WillowKoishi）

修改机制:
- 调整信号机、轨道物品的放置状态与客户端同步（WillowKoishi）

移除内容:

- 移除 4 个旧版地面信号机方块及其代码、模型、贴图、战利品表与语言条目：进站信号机（`station_entrance_signal`）、旧版调车信号机（`shunting_signal`）、信号机柱（`signal_pole`）与柱上信号机（`signal_pole_light`）（WillowKoishi）


### version 0.4.6-A.R.O.N.A. d.1510
##### 2026.10.25

添加功能:

- 新增六种涂蜡耐候钢方块，分别对应原有六个耐候钢氧化阶段（WillowKoishi）
- 新增 NeoForge oxidizables Data Map，定义耐候钢各氧化阶段之间的演变关系（WillowKoishi）
- 新增 NeoForge waxables Data Map，为六种耐候钢氧化阶段指定对应的涂蜡方块（WillowKoishi）
- 新增六种耐候钢涂蜡配方，使用蜂巢与对应氧化阶段的耐候钢方块进行无序合成（WillowKoishi）
- 新增六种涂蜡耐候钢配方解锁进度及对应掉落表（WillowKoishi）
- 新增 QJBogeyStationPreview 客户端车站预览机制，根据车站轨道方向自动确定前进型 QJ 转向架的预览朝向（FlycatFeimao, WillowKoishi）
- 新增标准轨道专用破坏及命中粒子系统，根据轨道实际 VoxelShape 几何生成 TerrainParticle（FlycatFeimao, WillowKoishi）

修改机制:

- 重构 SimpleBogeyRenderer 的 Flywheel 实例渲染流程，新增 ModelInstances 管理对象，按 PartialModel 分类复用 TransformedInstance（flycatfeimao)
- 将转向架渲染过程中的实例输出及矩阵状态调整为 ThreadLocal 管理，避免共享可变渲染状态（flycatfeimao)
- 调整 QJ 转向架渲染方向读取机制，实际组装列车使用 AssemblyDirection，车站预览使用 HeXieQJPreviewDirection（flycatfeimao)
- 新增 HeXieQJPreviewDirection 方向数据，并加入 datafix.Constants（flycatfeimao)
- 为 Create StationBlockEntity 增加客户端 StationPreviewBehaviour，定期扫描车站连接轨道及附近 QJ 转向架（flycatfeimao)
- 调整 QJ 转向架车站预览搜索流程，使用 Create 最大组装长度限制搜索范围，并清理失效及未加载的车站记录（flycatfeimao)
- 调整 TrackBlockInit，为标准轨道注册 StandardTrackRenderProperties（flycatfeimao)
- 新增 TrackParticleGeometry，根据轨道 VoxelShape 的 AABB 分布计算破坏粒子及命中粒子的位置（flycatfeimao)
- 调整耐候钢方块注册，新增六种涂蜡方块并纳入原有创造模式分类（flycatfeimao)
- 调整耐候钢方块的工具挖掘标签，完善普通及涂蜡耐候钢的工具要求（flycatfeimao)
- 重构 ConnectionLine 与 LineMapScreenWidget 的线路图绘制流程，使用 BufferBuilder 批量提交连接线几何（flycatfeimao)
- 调整 StationButton 物品图标绘制接口，改用 GuiGraphics 管理 GUI 物品渲染（flycatfeimao)
- 调整 RenderablePicture，新增接受 GuiGraphics 的图片绘制及延迟绘制接口（flycatfeimao)
- 调整 RenderableItem 内部物品绘制流程，统一使用 GuiGraphics（flycatfeimao)
- 调整 AutomaticControlCouplingScreen 的标签列表更新、索引同步、可见性判断及滚动显示流程（flycatfeimao)
- 调整 ACCTagBox 列表索引更新机制，避免标签增删后显示序号与实际列表位置不一致（flycatfeimao)
- 为 SeatYZBlock 增加 SN_SHAPE、WE_SHAPE 静态形状缓存，避免重复执行 VoxelShape 合并（flycatfeimao)
- 调整 LacqueredBoardEntity，新增可指定最大文本条数的 getRenderMessages 重载方法，渲染端限制展示文本数量为六条（flycatfeimao)

修复问题:

- 修复电动栅栏门自定义模型的遮挡及光照处理问题，为 ElectricFenceDoor 增加 noOcclusion 属性（flycatfeimao)
- 修复 ElectricFenceDoorRenderer 模型亮度计算，综合当前方块及上方方块的光照数据（flycatfeimao)
- 修复 CustomRenderedDoorRenderer 未正确向左右门模型传递 packed light 和 overlay 的问题（flycatfeimao)
- 调整 CustomRenderedDoorEntity 及 OBJRenderableEndFaceEntity 的门状态读取方式，直接使用自身 BlockState 获取 OPEN 状态（WillowKoishi）
- 完善自动控制联轴器 GUI 标签列表变化后的滚动位置及可见状态更新（WillowKoishi）

修改美术资源:

- 新增六种涂蜡耐候钢方块状态及物品模型，复用对应原始氧化阶段的模型资源（WillowKoishi）
- 调整耐候钢相关方块的镐挖掘及石质工具挖掘标签（WillowKoishi）
- 调整漆板 Logo 的垂直缩放比例（WillowKoishi）
- 移除旧版未继续使用的 hexie GUI 图片资源（WillowKoishi）

修改语言文件:

- 更新 CR200J 车型显示名称，将原 cr200j 修正为 CR200J1（WillowKoishi）
- 调整涂蜡耐候钢各氧化阶段的中文名称（WillowKoishi）
- 修正 DF11G 转向架适用机车说明文本（WillowKoishi）

整理代码:

- 移除旧版无实际用途的 InternalTestUtil 测试类及其初始化调用（WillowKoishi）
- 整理 QJ 转向架预览方向数据及相关客户端渲染实现（WillowKoishi）

其他:

- 更新模组展示名称，由 HeXie 调整为 CRH（WillowKoishi）
- 更新 Manifest Specification-Title，由 HeXie 调整为 CRH（WillowKoishi）
- 更新模组 Logo 文件名称，由 hexie.png 调整为 crh.png（WillowKoishi）
- 更新模组官网地址及作者元数据（WillowKoishi）
- 更新模组版本号至 0.4.6-A.R.O.N.A.（WillowKoishi）

### version 0.4.5-A.R.O.N.A. d.1509
##### 2026.10.24

修改机制:

- 重构 TrainBogeyClientSync 客户端列车转向架同步机制，移除每个客户端 Tick 遍历 Create 全部列车及车厢的旧实现（flycatfeimao)
- 新增 LOADED_CARRIAGES 集合，通过 EntityJoinLevelEvent 和 EntityLeaveLevelEvent 追踪当前客户端世界中已加载的 CarriageContraptionEntity（flycatfeimao)
- 调整转向架同步流程，直接通过已加载的列车车厢实体获取对应 Carriage，避免反复调用 anyAvailableEntity() 搜索可用实体（flycatfeimao)
- 增加客户端世界切换检测，在切换世界或退出世界时清理旧车厢实体缓存（flycatfeimao)
- 保留原有 DF11G 前进型蒸汽机车 QJ 转向架速度数据更新及方向计算逻辑（flycatfeimao)

重构 GUI:

- 移除旧 ImageInit 图片注册系统及 ResourceUtil 图片资源辅助类，新增 GuiImageCache 统一管理 GUI 图片资源（flycatfeimao)
- 新增 ImageData 图片数据结构，集中管理图片资源位置、BufferedImage、原始字节及图片尺寸（flycatfeimao)
- 新增 GUI_IMAGES 图片缓存及 PENDING_IMAGES 待加载列表，避免重复创建和加载相同图片资源（flycatfeimao)
- 新增 BOGEY_PREVIEWS 转向架预览图片缓存，集中加载 HXStandardBogey 与 DF11GBogey 对应的预览图片（flycatfeimao)
- 重构图片注册及延迟加载流程，在首次 GUI 渲染时统一处理待加载图片（flycatfeimao)
- 修改 RenderablePicture，增加图片宽高缓存及尺寸变化检测，仅在图片尺寸变化时重新计算 UV 坐标（flycatfeimao)
- 增加图片尺寸无效时的保护逻辑，避免未完成加载的图片进入正常渲染流程（flycatfeimao)
- 重构 BogeyCheckOverlay，将转向架名称、速度标签、说明文本及预览图片等内容提前准备，减少渲染阶段重复计算（flycatfeimao)
- 完善 DF11G 转向架预览图缺失时的回退处理（WillowKoishi）

重构 Overlay:

- 将 HexieOverlayInvoker 重构为 OverlayManager，统一管理 Overlay 的添加、查重、渲染及清理（flycatfeimao)
- 将 OverlayRenderEvent 移入 OverlayManager，整理客户端 GUI 渲染事件处理流程（flycatfeimao)
- 调整转向架检查悬浮层的触发与清理机制，继续支持玩家在 10 格范围内检查和谐转向架（WillowKoishi）
- 修正 HexieOverlay 接口中的 getDiscriptionName 方法拼写，统一为 getDescriptionName（WillowKoishi）
- 将原 ClientEventsForge 中的信号机 ValueSettingsScreen 替换逻辑独立整理为 SemaphoreScreenEvents（WillowKoishi）
- 移除旧版无实际功能的 ClientEvents 及相关事件包装类（WillowKoishi）

整理代码:

- 将 DF11G、和谐标准转向架渲染器由 blocks/bogeys 迁移至 client/render/bogey（flycatfeimao)
- 将 ThroughSignalRenderer 由 blocks/semaphore/through 迁移至 client/render/blockentity（flycatfeimao)
- 将 PartialModelInit 由 init/partial_model 迁移至 init/client（flycatfeimao)
- 统一客户端渲染器、部分模型及相关初始化代码的包结构（flycatfeimao)
- 将 ALLItemInit 重命名为 AllItemsInit（flycatfeimao)

修改注册标识:

- 调整 BogeyEntityInit、TrackBlockInit 中的标准转向架注册标识（WillowKoishi）
- 调整相关方块状态、掉落表、镐挖标签及模型资源引用（WillowKoishi）

修改美术资源:

- 调整 CW-2 转向架 OBJ 材质文件中的贴图引用路径（WillowKoishi）
- 调整标准转向架及 SW160 转向架相关 Blockstate 的模型资源路径（flycatfeimao)
- 更新中英文语言文件中的标准转向架及 25 系蓝图物品翻译键（WillowKoishi）
- 保留原有 OBJ 几何及 PNG 贴图内容，主要进行资源命名及引用整理（WillowKoishi）

其他:

- 更新模组版本号至 0.4.5-A.R.O.N.A.（WillowKoishi）

### version 0.4.4-A.R.O.N.A. d.1509
##### 2026.10.24

其他:

- 更新模组版本号至 0.4.4-A.R.O.N.A.（WillowKoishi）
- 更新 META-INF/MANIFEST.MF 中的 Implementation-Version。（WillowKoishi）
- 更新 META-INF/neoforge.mods.toml 中的模组版本声明。（WillowKoishi）

### version 0.4.3-A.R.O.N.A. d.1509
##### 2026.10.24

添加功能:

- 为硬座方块增加基于玩家点击位置的坐席选择机制，将单个硬座划分为四个独立坐席位置（flycatfeimao)
- 新增坐席占用检测与最近空位分配机制，当目标坐席已被占用时自动寻找可用位置（WillowKoishi）
- 完善硬座乘客上下座交互，支持根据玩家实际点击位置分配乘坐位置（WillowKoishi）
- 为 Create 组装列车中的硬座增加独立坐席定位机制，支持四个坐席位置的乘客偏移计算（WillowKoishi）
- 新增组装列车硬座交互网络包 SeatYZContraptionInteractionPacket，向服务端请求指定坐席位置（flycatfeimao)
- 新增 ContraptionSeatPositionPacket 及 ContraptionSeatPositionCache，实现组装列车乘客坐席位置的服务端同步与客户端缓存（flycatfeimao)
- 为色灯信号机新增三种灯色方案：上红下绿、上白下蓝（默认）、上红下黄（WillowKoishi）
- 为色灯信号机增加空手长按右键并拖动的灯色方案选择交互，使用 Create ValueSettings 系统进行配置（WillowKoishi）
- 完善和谐自定义 25 系蓝图与 Create 原生蓝图系统的兼容，支持自定义 SchematicItem 在蓝图炮、部署器及网络同步流程中的识别（flycatfeimao)
- 调整 Create 蓝图编辑及提示界面的图标显示，手持 25G 蓝图时使用对应的自定义蓝图图标（WillowKoishi）

修复问题:

- 修复带壳轨道在方块状态更新过程中可能丢失方块实体的问题，增加轨道外壳状态保护（flycatfeimao)
- 修复带壳轨道在客户端接收 RemoveBlockEntityPacket 时可能被错误移除方块实体的问题（WillowKoishi）
- 完善带壳轨道的服务端数据保存及客户端同步机制（flycatfeimao)

修改机制:

- 重构 SeatYZBlock 硬座交互逻辑，根据点击位置计算四个独立坐席的局部坐标（flycatfeimao)
- 为 Create AbstractContraptionEntity 增加硬座乘客位置处理，接管组装列车中硬座乘客的坐席分配及位置计算（WillowKoishi）
- 增加 HardSeatPositionRequest，使用实体 Tag 暂存指定坐席位置请求（WillowKoishi）
- 完善组装列车座位映射更新，兼容 Create 原有 ContraptionSeatMappingPacket，并增加和谐自定义坐席位置同步（WillowKoishi）
- 调整乘客上下座时的坐席缓存更新及清理流程（flycatfeimao)
- 调整 ThroughSignalBlockEntity，新增 ScrollValueBehaviour 灯色方案配置，支持三个可选方案（WillowKoishi）
- 新增 CenteredSemaphoreValueSettingsScreen，调整信号机灯色设置界面的初始鼠标定位与选择提交逻辑（WillowKoishi）
- 调整客户端 ScreenEvent 处理流程，为和谐信号机使用自定义 ValueSettings 设置界面（flycatfeimao)
- 将硬座方块注册 ID 由 yz_seat2 调整为 seat_yz，同步调整相关资源路径及语言键（WillowKoishi）
- 将 seat_yz、seat_rz 加入 Create 的 seats 方块标签（flycatfeimao)
- 调整 MixinSchematicSyncPacket、MixinSchematicannonInventory 及 MixinDeployerMovementBehavior，完善自定义蓝图的识别与处理（flycatfeimao)
- 调整 MixinSchematicEditScreen、MixinSchematicPromptScreen，支持自定义 25G 蓝图图标显示（WillowKoishi）
- 重构 MixinTrackBlockEntity，使用新的状态及网络包拦截机制保护带壳轨道方块实体（flycatfeimao)
- 增加 CreativeModeInventoryScreenAccessor，完善创造物品栏当前分类读取（WillowKoishi）
- 调整 Overlay 管理机制，增加重复 Overlay 检查及清理逻辑（flycatfeimao)

整理代码:

- 重整车辆方块、方块实体、客户端渲染、菜单及创造物品栏相关 Java 包结构（WillowKoishi）
- 将 train_carriage、tile_entity、client/menus 等旧目录调整为 carriage、blockentity、menu 等新目录（WillowKoishi）
- 统一调整信号机、转向架、轨道及车厢相关实现的包路径（flycatfeimao)
- 修正多个历史类名拼写，包括 FluorescentLightBlock、MultiType25ZMidBlock、CeilingShelfBlock、LacqueredBoardBlock、MegaphoneBlock 等（flycatfeimao)
- 整理自定义蓝图工具、车厢面板分类及客户端工具类的组织方式（WillowKoishi）

修改依赖:

- 将 Create 依赖版本范围由 [6.0.11,6.1) 放宽至 [6.0.10,6.1)（WillowKoishi）

修改美术资源:

- 重命名 YZ 硬座方块状态、模型、物品模型及掉落表资源路径，由 yz_seat2 调整为 seat_yz（WillowKoishi）
- 保留原有硬座模型几何及贴图内容，统一资源命名（WillowKoishi）

其他:

- 更新模组版本号至 0.4.3-A.R.O.N.A.（WillowKoishi）
- 更新中英文语言文件中的硬座及色灯信号机说明（WillowKoishi）
- 更新 Create 座位方块标签，兼容和谐两种座椅（WillowKoishi）


### version 0.4.2-A.R.O.N.A. d.1509
##### 2026.10.24

修改内容:

- 更新模组版本号至 0.4.2-A.R.O.N.A.（WillowKoishi）

其他:

- 更新 META-INF/MANIFEST.MF 中的 Implementation-Version。（WillowKoishi）
- 更新 META-INF/neoforge.mods.toml 中的模组版本声明。（WillowKoishi）

### version 0.4.1-A.R.O.N.A. d.1509
##### 2026.10.24

修复问题:

- 修复列车转向架客户端同步过程中可能出现的空指针异常，增加车厢对象空值检查（flycatfeimao)
- 修复转向架同步时转向架对象及其数据为空导致的异常，增加保护性返回（flycatfeimao)
- 调整转向架样式及尺寸判断逻辑，避免在被比较对象为空时调用 equals 导致异常（flycatfeimao)

修改机制:

- 调整 TrainBogeyClientSync 转向架数据同步流程，完善车厢及转向架对象的空值处理（flycatfeimao)
- 调整转向架样式与尺寸比较顺序，改用目标样式及尺寸对象进行比较（flycatfeimao)

修改效果:

- 为和谐标准转向架样式 HXSTANDARDBOGEY 启用 POOF 烟雾粒子，替代原先不指定烟雾粒子的配置（flycatfeimao)
- 保留原有 CRIT 接触粒子及 Create TRAIN2 转向架运行音效（flycatfeimao)

其他:

- 更新模组版本号至 0.4.1-A.R.O.N.A.

### version 0.4.0-A.R.O.N.A. d.1508
##### 2026.10.23

添加功能:

- 新增转向架检查悬浮层的自动触发机制：玩家准星指向 10 格内的和谐客车或机车转向架，且满足视线检测条件时，自动显示转向架信息面板；展示对应转向架样式、尺寸及预览信息（flycatfeimao)
- 完善转向架检查悬浮层动画，增加 DF11G 转向架专用预览图及动画步进控制（flycatfeimao)

修改机制:

- 重构转向架注册构建器，客车及机车转向架支持分别指定顶部模型资源路径，避免不同车型共用错误的转向架顶部模型（flycatfeimao）
- 修正 CW-2、DF11G、SW160 等转向架的轴向模型旋转映射，调整 X、Z 轴对应的模型朝向（flycatfeimao）
- 修正 PK209P 转向架模型引用，改用专用 `pk209p/pk209_top` 模型，替换原先错误引用的 CW-2 顶部模型（WillowKoishi）
- 修正 SW220K 转向架模型引用，改用专用 `sw220k/sw220k_top` 模型，替换原先引用的 CW-2 顶部模型（WillowKoishi）
- 调整前进型蒸汽机车转向架顶部模型，改用机械动力原版转向架顶部模型（flycatfeimao）
- 调整 DF11G 转向架速度动画数据更新接口，移除旧版方向布尔参数及相关方向判定辅助逻辑（WillowKoishi）
- 调整色灯信号机注册标识，将原 `through_signal` 注册项重命名为 `hx_semaphore`，同步调整方块实体注册、模型路径、方块状态、掉落表及镐挖标签（WillowKoishi）
- 调整客户端 Overlay 渲染流程，增加玩家及世界状态检查，完善转向架检查面板的自动显示与清理（(flycatfeimao)）
- 将旧 Overlay 基类调整为抽象类，精简通用渲染接口（WillowKoishi）
- 调整标准轨及无砟轨 OBJ 模型，重新整理轨枕、左右轨段的几何顶点坐标及法线数据（WillowKoishi）
- 调整 DF11G 排障器及 BSP25T 空调方块的形状定义（WillowKoishi）
- 清理旧客户端命令注册及内置资源包注册入口，简化客户端初始化流程（flycatfeimao）
- 整理玩家视线检测及相关几何计算工具，移除不再使用的辅助方法（flycatfeimao）

新增 / 修改美术资源:

- 增加 CRH 中国铁路高速标识（WillowKoishi）
- 重整标准轨枕、左右轨段及无砟轨枕 OBJ 模型资源（WillowKoishi）
- 更新中英文语言文件，将创造物品栏翻译键统一调整为 `itemGroup.hexie.*` 命名空间 (flycatfeimao)

移除内容:

- 移除旧版导航访问 Mixin `AccessorNavigation`（flycatfeimao)
- 移除旧版转向架方块实体渲染 Mixin `MixinBogeyBlockEntityRenderer`（flycatfeimao)
- 移除旧版列车车厢实体渲染 Mixin `MixinCarriageContraptionEntity`（flycatfeimao)
- 清理旧版动画工具类，包括 `Animation`、`AnimationKeyFrame`、`IAnimation` 及 `IBlockEntityAnimateable`（flycatfeimao)
- 清理旧版外部资源管理及 XML 处理工具，包括 `ExternalResourceManager`、`ExternalResource`、`ResourceIO` 及相关 XML 类（flycatfeimao)
- 清理旧版共用转向架渲染辅助类、废弃的轨道形状计算工具及其他未使用的通用工具类（flycatfeimao)
- 清理旧版重复的车厢端面、车厢板及空调方块实现类（flycatfeimao)

其他:

- 更新模组图标资源及相关客户端初始化实现（flycatfeimao)

### version 0.3.10n-izayoi_sakuya-rc1 d.1508
##### 2026.10.23

版本迁移:

- 将 Minecraft 1.19.2 Forge 工程适配至 Minecraft 1.21.1 NeoForge，使用 Java 21 及 Create 6.0.11（flycatfeimao）
- 将原有方块、物品注册及生命周期处理适配为 NeoForge DeferredRegister 和 EventBus (flycatfeimao)
- 调整模型资源定位、客户端初始化、方块实体及网络接口的版本适配 (flycatfeimao)

迁移功能:

- 迁移 25 系客车、统型 CR200J、DF11G、HXD3D 及前进型蒸汽机车相关部件 (WillowKoishi)
- 迁移标准轨、无砟轨、无枕轨及 CW2、209P、SW160、SW220K、DF11G 等转向架 (WillowKoishi)
- 迁移原有信号机、站台、标识牌及铁路地面设施 (WillowKoishi)
- 迁移售票机、储值卡、车票、国铁闸机及线路图相关功能 (flycatfeimao)
- 迁移车厢编号、速度标、标牌编辑及蓝图系统 (flycatfeimao)
- 迁移耐候钢及相关配方、氧化状态 (WillowKoishi)
- 迁移车门交互、车厢内饰及相关动态模型 (WillowKoishi)

修改机制:

- 调整 Create 转向架注册、轨道模型及相关渲染实现 (flycatfeimao)
- 迁移原有 Create 蓝图交互及相关 Mixin (flycatfeimao)
- 调整车辆、转向架、车厢及信号系统的资源注册与客户端初始化 (flycatfeimao)


---
### version 0.3.9-izayoi_sakuya-rc1 d.554
##### 2024.3.13

修改机制:

- 修改通过信号机信号灯的渲染类型，并扩大信号灯的渲染范围（Zlw380）

移除内容:

- 彻底删除此前停用的旧版色灯信号机相关源码与注册项，包括 `KYSemaphoreBlock`、`KYSemaphoreBlockEntity`、`KYSemaphoreItem`、`KYSemaphoreRenderer` 及 `KYEdgePointTypes`（Zlw380）
- 移除转向架径向快捷选择菜单及其服务端／客户端处理与网络包（`RadialBogeyCategoryMenu`、`BogeyCategoryHandlerClient`、`BogeyCategoryHandlerServer`、`BogeyStyleSelectionPacket`）和压路机替换轨道扩展 `TrackReplacePaver`（Zlw380）
- 清理不再使用的轨道／转向架／网络 Mixin 与底层工具类，包括 `MixinBogeyInstance`、`MixinTrackRenderer`、`MixinTrackTargetingClient`、`MixinAbstractBogeyBlock`、`ServerGamePacketListenerMixin`、`ClientPacketListenerMixin`、`PacketsInit`、`PacketSet`、`C2SPacket`、`OverridableSignalPacket`、`RegistrationListening` 及 `TextUtils`（Zlw380）

新增 / 修改美术资源:

- 调整耐候钢锭与耐候钢板的物品贴图（WillowKoishi）

其他:

- 更新 `mods.toml` 中的模组主页地址，将 Create 依赖更新至 0.5.1.f-332，并将开发版本号更新为 `0.3.9-izayoi_sakuya-rc1`（Zlw380）

---
### version 0.3.8-izayoi_sakuya d.532
##### 2024.2.20

修改机制:

- 规范化并重制资源读取方式，降低资源加载异常的发生概率，并进一步减少 Mixin 使用（MegumiKasuga）

移除内容:

- 移除客户端覆层 Mixin（`MixinForgeGui`）并删除冗余工具类 `PlayerFocusingBlockPredicateUtil`（MegumiKasuga）

---
### version 0.3.8-izayoi_sakuya d.529
##### 2024.2.17

修改机制:

- 获取转向架信息暂时不再需要佩戴工程师护目镜（MegumiKasuga）
- 为新版接触网支架补充操作工具提示（MegumiKasuga）
- 调整可动方块交互相关的 Mixin 实现（MegumiKasuga）

修复问题:

- 修复 SW160 转向架与前进型转向架的模型及贴图显示问题（MegumiKasuga）

移除内容:

- 移除 `MixinSimpleBlockMovingInteraction`，减少对机械动力可动方块交互的 Mixin 侵入（MegumiKasuga）

---
### version 0.3.8-izayoi_sakuya d.528
##### 2024.2.16

添加方块（组）:

- 统型 CR200J 车头、动力车门、拖车车门与滑动门、车梯、滑动门／转轴门端面、直排便池、宽窗／密封宽窗／密封小窗／厕所窗、车头弧线／复兴号／CR 标志／无黑带／弧线过渡段等上中下厢板、裙板、侧裙板、车棚与中央车棚（Desert_Walker、WillowKoishi、MegumiKasuga）
- SW160 转向架（Zlw380、WillowKoishi）
- 无砟轨道、无枕轨道及配套传送门轨道适配（Zlw380、WillowKoishi）
- 通过信号机（Zlw380）
- 创造发电机（MegumiKasuga）
- 耐候钢块及其 6 种锈蚀阶段与对应涂蜡变体（MegumiKasuga、WillowKoishi）
- 原色 25Z 车厢地板样式地毯（MegumiKasuga）

添加物品:

- 可动方块控制器、自动控制联轴器（MegumiKasuga）
- 耐候钢锭、耐候钢粒（MegumiKasuga）
- 标准轨、无砟轨道与无枕轨道半成品（HTony03）

添加功能:

- 实现可动方块自动遥控与联轴器绑定系统，支持对车门与 CR200J 车头整流罩／雨刮器进行实体态遥控（MegumiKasuga）
- 实现接触网供电电网底层与多线程任务队列调度，并补充部分 GUI 覆层显示（MegumiKasuga）
- 补充生存模式基础支持、蓝图桌合成表底层及 XML 解释器，并调整车厢分类侧栏与自动化 RenderType 注册（MegumiKasuga）
- 为矮型色灯信号机补充使用提示，使压路机不会破坏新增轨道类型（Zlw380）

修改机制:

- 以新版接触网替换旧版接触网并废弃旧版接触网系统（Desert_Walker、MegumiKasuga）
- 调整车门与塞拉门开关动画实现方式，统一车厢板采集、镶字与转向架组装前后朝向逻辑（MegumiKasuga、Zlw380）

修复问题:

- 修复方块标签失效、挖掘掉落缺失、服务端物品栏同步及资源读取异常，修正 25 系车厢涂蜡右键音效（MegumiKasuga、WillowKoishi、HTony03）

修改名称:

- 将原「耐候钢（`weathering_resistant_steel`）」与「一小块耐候钢（`weathering_resistant_steel_piece`）」调整为「耐候钢锭（`weathering_resistant_steel_ingot`）」与「耐候钢粒（`weathering_resistant_steel_nugget`）」（MegumiKasuga）
- 将「未完成的标准轨（`uncompleted_standard_track`）」更名为「标准轨（半成品）（`incomplete_standard_track`）」（HTony03）

移除内容:

- 停用并移除依赖于机械动力列车信号机的色灯信号机（`ky_semaphore`）方块与方块实体注册，并清理 `ThroughSignalBlockEntity` 中的冗余信号状态枚举（Zlw380）
- 移除早期旧版 `widepanel_cr200j_marshalled_mid` 方块、方块状态与模型，拆分为多类独立的统型 CR200J 车窗方块（MegumiKasuga）
- 清理 `develop_art_resource/cr200j/垃圾桶/` 目录下的 12 个废案源模型与贴图文件（WillowKoishi）
- 更改车门动画实现后，移除 4 个旧版 CR200J 车门开启状态静态模型（`door_bottom_open`、`door_top_open` 及镜像版本）（MegumiKasuga）
- 移除废弃的 `MixinModelBakery`、旧版战利品表数据生成器（`KuayueLootTableProvider`、`KuayueBlockLoots`）、旧界面按钮控件 `ImageButton`，以及电网多线程重构中废弃的 `ChargedGraphTask`、`ChargedGraphSavedData`、`MergeGraphTask`、`SplitGraphTask`（MegumiKasuga）
- 移除过时的耐候钢压制／合成配方、旧标准轨压制配方及重复的 `ventiduct_25b` 配方，并清理标准轨旧物品贴图 `track_standard.png` 与冗余轨枕贴图（HTony03、MegumiKasuga、Zlw380）

新增 / 修改美术资源:

- 更换调车信号机、标准轨、无砟轨、无枕轨及传送门轨道的模型与贴图（Zlw380、WillowKoishi、Desert_Walker）
- 调整耐候钢锭、耐候钢粒与螺丝钉贴图（MegumiKasuga）

新增 / 修改数据资源:

- 补充并重构大批方块与物品合成表，新增并调整进度（成就）及教程内容（HTony03、WillowKoishi）

---
### version 0.3.6-izayoi_sakuya d.411
##### 2023.10.22

添加方块（组）:

- 前进型蒸汽机车锅胴（WillowKoishi）
- 前进型动轮转向架，包含曲柄、月牙板、连杆、偏心杆、十字头、鞲鞴杆、结合杆、合并杆、汽阀杆、半径杆、压油机、回动机及台架架体联动动画（WillowKoishi、Zlw380）
- 新版接触网 A 型内／外侧支架、C 型 1／2 号支架、D 型内／外侧挂架、绝缘子、绝缘子悬架与新版接触网路端配重（MegumiKasuga）

添加物品:

- 原色 25B、25G、25K、25T、25Z 车厢内置蓝图（MegumiKasuga）

添加功能:

- 完善内置蓝图系统与新版接触网外围接口、悬链线算法、最大斜率／最大连接数限制及剪线钳预览功能（MegumiKasuga）
- 新增客户端 Overlay 覆层渲染框架（MegumiKasuga）
- 支持在转向架渲染器中读取列车速度与运行方向（Zlw380）

修复问题:

- 修复车厢号码牌无法更新、接触网客户端同步异常及椅子无法随组装车厢旋转的问题（MegumiKasuga）

移除内容:

- 删除仅用于信号机测试的 21 个临时 `ky_semaphore` 臂板／灯具模型与贴图资源（Zlw380）
- 删除不再使用的 `data_fixer` 接口体系及旧注册类 `KYDataFixers`（Zlw380）
- 替换为分体模型与新贴图后，移除前进型动轮旧版整体模型 `wheel_group`、`wheel_group2` 及旧贴图 `wheel_group.png`（Zlw380）
- 移除旧版接触网类与网络包（`GeneralHyperbolic`、`GeneralStraight`、`CatenaryGridConnectPacket`、`CatenaryGridInitPacket`、`CatenarySaveDataUpdatePacket`、`IGridModel`）、测试贴图 `test2.png`、旧椅子旋转 Mixin（`AccessorContraptionRotationState`）以及内置思源黑体字体文件 `source_han_sans_cn-medium.ttf` 与配置（MegumiKasuga）

新增 / 修改美术资源:

- 新增 5 种接触网路端配重模型并完善配重三种状态显示，修改三种接触网线轴的物品贴图与中文翻译（MegumiKasuga）

其他:

- 新增英文版开发日志 `DevLog_EN.md`（HTony03）

---
### version 0.3.5-izayoi_sakuya d.369
##### 2023.9.10

添加方块（组）:

- 原色 25Z 车厢完整组件，包括粗腰线／细腰线／厕所外墙下厢板、车厢一侧中厢板、席位等级标志窗、宽窗／小窗／车厢一侧小窗／厕所窗、车厢门、直排式便池、上端面（普通／空调端）、车棚、中央车棚及车厢空调（Desert_Walker、MegumiKasuga、WillowKoishi）
- 色灯信号机（`ky_semaphore`）原型（Zlw380）

添加物品:

- 一些钉子、一小块耐候钢、耐候钢棒、钢线与未完成的标准轨等合成材料（HTony03）

添加功能:

- 完成内嵌蓝图系统基础功能，并使蓝图可在创造物品栏中取用（MegumiKasuga）
- 实现全部车窗与车门开启交互及开关音效，支持车梯开关及使用带颜色的刷子切换 25Z 席位等级与中厢板数字（MegumiKasuga、WillowKoishi）

修复问题:

- 修复 25Z 车门渲染与开启异常、行李架渲染问题、车厢类型牌渲染问题以及斧头挖掘标签丢失的问题（MegumiKasuga）

移除内容:

- 隐藏 `ky_standard_bogey` 转向架方块的独立物品注册，改为通过转向架样式切换选用（MegumiKasuga）
- 将 25Z 下厢板拆分为多种变体后，移除旧版 `panel_25z_original_bottom` 方块及模型（MegumiKasuga）
- 精简合成材料物品注册，删除冗余类 `mixture.java` 与 8 个独立合成材料物品类，并移除旧 `ItemInit.java`、`TrainPanelItem.java`、`Env.java` 及临时 `Config.java`（MegumiKasuga、HTony03、Zlw380）
- 清理未使用的音效 `beep_ticket_vendor.ogg`、旧物品贴图 `train_panel_sign_item.png` 以及错误的原版 `minecraft:signs` 方块标签文件（MegumiKasuga）

新增 / 修改美术资源:

- 更新 25Z 车梯贴图并补充 25T 动态图标，修正 25Z 席位等级模型与中厢板贴图位置（MegumiKasuga、WillowKoishi）

新增 / 修改数据资源:

- 补充多项方块与物品合成表、中文翻译与进度（成就）内容，整理合成材料目录结构（HTony03）

其他:

- 引入 GitHub Actions 构建与 Google Java Format 自动化工作流（Yjn024）

---
### version 0.3.2-izayoi_sakuya d.358
##### 2023.8.30

添加方块（组）:

- 原色 25Z 车厢下／中／上厢板、端面、车梯与地板（WillowKoishi、MegumiKasuga）
- 电动围栏、电动围栏门（MegumiKasuga）
- 合并 Lead Beyond（引向超越）内容：软座席、硬座、硬座车小桌板、行李架、闸机、国铁闸机、售票机（WillowKoishi、MegumiKasuga、Radekemia Haruka）
- 车种标签、车厢号码贴纸、水牌贴纸与车厢速度等级贴纸方块（MegumiKasuga）
- 浦镇 209P 转向架（含无轴发及反向版本）、SW220K 转向架（含反向版本）、DF11G 转向架完善版本（Zlw380、WillowKoishi）

添加物品:

- 耐候钢、耐候钢板、绿色刷子（HTony03）
- 刷子、带颜色的刷子、列车运行区段指示牌（水牌）、贴纸（MegumiKasuga）
- 合并 Lead Beyond 内容：单程票（后更名为乘车报销凭证）、红票、储值卡（MegumiKasuga）

添加功能:

- 支持创建、编辑、复制粘贴及随机生成车厢号、车厢编号、水牌与车厢速度标，提供颜色修改界面与预设，并补全生存／冒险模式适配与粒子音效（MegumiKasuga）
- 支持使用扳手右键转向架底部调整转向架朝向，适配 Create: Steam 'n' Rails（汽鸣铁道）轨道渲染（Zlw380）
- 支持在售票机上绘制线路图并购买指定区间车票（MegumiKasuga）
- 整理创造物品分类与车厢板排列顺序（MegumiKasuga、WillowKoishi、HTony03）

修复问题:

- 修复转向架在组装列车时反方向渲染、剪贴板失效及创造物品栏异常等问题（Zlw380、MegumiKasuga）

修改名称:

- 将「单程票」更名为「乘车报销凭证」（MegumiKasuga）

移除内容:

- 废弃并在创造物品栏中隐藏旧版刷绿 25B 窗户（`panel_25b_marshalled_window`）与刷绿 25 系列窗户（`panel_25_marshalled_window`）（MegumiKasuga）
- 移除早期未采用的矿物混合物翻译键 `item.kuayue.mineral_mixture`、冗余键 `block.kuayue.Carrier` 及旧工具提示键 `item.kuayue.colored_brush.tooltip`（HTony03、MegumiKasuga）
- 执行代码整理与架构合并时，删除旧版 `TrainPanelSignBlock`、`TrainPanelSignBlock2`、`TrainPanelSignBlockEntities`、`OrdinaryTrainSkirtPanelBlock`、旧版 `TrainSpeedSign*`、`WoodTypeInit`、`ModSetup`、`PlayerSelection`、旧大写 `Catenary/` 目录类、错误放置于 `c2s` 的 3 个 S2C 数据包、旧 `ElectricFenceDoorLeftModel` 及失效的 `MixinCarriageParticles`（MegumiKasuga）
- 删除测试图片 `genshin.jpg`、旧版模组图标 `kuayue.png`、旧 `cr_tunst_0_L_open.json` 闸机模型及多余的 `sw220k_top_lh.json` 模型文件（MegumiKasuga、WillowKoishi、Zlw380）

新增 / 修改美术资源:

- 修改软座席与硬座贴图，新增座椅模型资源（Desert_Walker）
- 补充 209P、SW220K 与 DF11G 转向架模型，更新模组横幅与水牌物品贴图（WillowKoishi、MegumiKasuga）

新增 / 修改数据资源:

- 补充与修正多批方块、物品及绿色刷子合成表，初步引入进度（成就）系统并校对英文翻译（HTony03）

---
### version 0.3.0-izayoi_sakuya d.336
##### 2023.8.8

添加方块（组）:

- 标准轨距铁轨（Zlw380）
- 长客 CW-2 转向架与 DF11G 转向架初版（Zlw380、WillowKoishi）

修改机制:

- 推进 Minecraft 1.19.2 迁移与轨道／转向架底层构建，使机械动力压路机不会破坏标准轨距铁轨，并禁用早期转向架快捷切换栏（MegumiKasuga、Zlw380）

移除内容:

- 清理轨道与转向架研发初期遗留的重复架构源码（`Bogeyss/`、`Tracks/standard_track/`、`KYStandardBogey*`、`RadialBogeyCategoryMenu`、`MultiLoader/` 旧接口与一批旧轨道 Mixin 等 76 个文件）及 `CustomTrackBlockStateGenerator`（Zlw380）
- 删除测试阶段的白桦木与金合欢木轨道模型、方块状态及贴图（`birch_track` 等 29 个文件）、未使用的道岔／车钩轨道覆盖层模型与贴图（29 个文件）、旧轨枕贴图与无用方块标签（Zlw380）
- 清理 `Blocks/Catenary/` 大写目录遗留的 45 个重复文件，以及旧 `TrainPanelBlock`、`TrackPlacementMixin`、未正常工作的车厢粒子 Mixin（`MixinCarriageContraptionEntity`、`AccessorCarriageParticles`）和旧原版路径贴图 `minecraft/textures/entity/signs/train_panel.png`（MegumiKasuga）

新增 / 修改美术资源:

- 补充 Patchouli 手册贴图与 25Z 转向架白模，调整转向架与旁承座模型（HTony03、WillowKoishi、MegumiKasuga）

新增 / 修改数据资源:

- 补充耐候钢测试代码与部分合成表，修正简体中文缺失翻译（HTony03）

---
### version 0.2.4-Patchouli d.263
##### 2023.5.27

添加方块（组）:

- 单臂受电弓（SS8 受电弓）（MegumiKasuga）

添加功能:

- 引入 Patchouli（帕秋莉手册）辞典框架（WillowKoishi）

修改机制:

- 适配 Create 0.5.1.x 与 Forge 40.2.5，补充单臂受电弓方块标签及跨版本兼容工具（WillowKoishi）

移除内容:

- 删除早期版本中实验失败的 DF11G 假转向架与旧车头方块实体／渲染源码，包括 `DF11GBogeyBlock`、`FakeDF11GBogeyBlock`、`DF11GBogeyTileEntity`、`DF11GFrontTileEntity`、`DF11GFrontInstance`、`FakeDF11GBogeyBehavior`、`FakeDF11GBogeyInstance`、`DF11GTileEntityRenderer`、`FakeDF11GBogeyRenderer` 及 `KYBuilderTransformers`（WillowKoishi）

其他:

- 补全接触网实体中文译名与英文翻译，更新版本 Logo（HTony03、ACS-resources、WillowKoishi）

---
### version 0.2.2-Patchouli d.249
##### 2023.5.13

修改机制:

- 将接触网下垂系数修正为 0.0007，将悬链线下垂系数先后修正为 120（`0.2.1-Patchouli`）与 160（MegumiKasuga）

修复问题:

- 修正入站信号机无法正常工作的问题（MegumiKasuga）

移除内容:

- 清理大小写目录重复引发的 `Blocks/Catenary/` 与旧 `catenary/` 包下 53 个冗余接触网源码文件（MegumiKasuga、WillowKoishi）

其他:

- 更新模组 Logo，并将 0.2.2 特性同步移植至 Minecraft 1.19.2（WillowKoishi）

---
### version 0.2.0-Patchouli d.248
##### 2023.5.12

添加方块（组）:

- 接触网系统方块：水泥接触网柱、工字钢接触网柱及其 45 度转角，接触网柱侧边挂点转接器及其 45 度转角，A 型内／外侧支架及 45 度转角，C 型 1／2 号支架及 45 度转角，A／C 类连接器与转接器，B 型悬挂式支架，1125／1600 规格接触网（含带承力索与挂点变体），接触网路端配重，坠砣与坠砣吊线，四类非接触网线缆挂点，龙门架及其水泥杆、金属杆、连接器与单／双侧接触网挂架及延长杆（MegumiKasuga）
- 月台方块（MegumiKasuga）

添加物品:

- 通用接触网、通用直线、通用悬链线、剪线钳（MegumiKasuga）

移除内容:

- 以新版多规格接触网支架体系替换旧版接触网支架后，移除旧 `catenary_grid`（旧接触网支架）与 `hang_catenary_grid`（悬吊接触网支架）的方块状态、模型及 17 个相关贴图文件，并移除旧物品贴图 `general_catenary.png`（MegumiKasuga）

新增 / 修改美术资源:

- 修改调车信号机模型与贴图（HTony03）

新增 / 修改数据资源:

- 更新部分方块与物品的合成表（HTony03）

---
### version 0.1.2-HoanMeirin d.155
##### 2023.2.8

新增 / 修改数据资源:

- 新增平滑石英竖半砖／1/4 砖／1/8 砖（含切石机配方）、黏土台阶与楼梯、绿色隔离栅栏、盲道、断合标、混凝土、火车餐 A 及 25B/G/K 车厢窗户等多组合成表，并整理配方目录与修正格式错误（HTony03）

其他:

- 更新机械动力 API 依赖与版本号，修正英文翻译并更新 README 进度清单（WillowKoishi、ACS-resources、Steve108）

---
### version 0.1.1-Cirno d.113
##### 2022.12.28

添加方块（组）:

- HXD3D 车头、通用厢板、「和谐」厢板、车棚、地板与驾驶室门（WillowKoishi、Radekemia Haruka）
- DF11G 设备间门、DF11G 机车端面（WillowKoishi）
- 原色 25B、25G、25K、25T 车厢端面与上端面（普通／空调端）、25K／25T 橡胶风挡端面与上端面，以及 25B/G 车厢隔离门（WillowKoishi）
- 原色 25B 登车梯，原色 25K／25T 塞拉门及配套塞拉门登车梯（WillowKoishi）
- 25 系列多类车窗：25B/G/K/T 宽窗、密封窗、错位窗、小窗、密封小窗、厕所窗、25G 砍头窗，25T 金属框／蓝色框车窗及 BSP25T 车窗（WillowKoishi）
- 25B/G/Z/K 车厢空调 1／2、中央车棚、上水箱、25B 车厢通气孔，BSP25T 中央车棚与空调、25T 卫生间排气扇，以及茶炉与原色 25B/G/K/T 直排式便池（WillowKoishi）
- 绿色隔离栅栏及其 45 度转角变体（WillowKoishi）

添加功能:

- 为受电弓添加右键升降弓交互（WillowKoishi）

修改机制:

- 调整车厢板厚度并修改 HXD3D 车头及驾驶室门模型（WillowKoishi）

修复问题:

- 修复新加入车窗的放置与朝向错误（WillowKoishi）

移除内容:

- 将 0.1.1 版本移植至 1.19.2 时移除重复的旧版 `Train25GLadderBlock.java` 源码文件（WillowKoishi）

---
### version 0.0.9-Rumia d.88
##### 2022.12.3

添加方块（组）:

- DF11G 排障器（含碰撞箱）与 DF11G 驾驶室门（WillowKoishi）

修改机制:

- 通过 Mixin 放宽机械动力轨道曲线长度限制，支持铺设更长的曲线轨道（WillowKoishi）
- 重构方块状态与模型 JSON 目录结构（WillowKoishi）

修复问题:

- 解决登车梯引发的闪退及导致上方车门错位的问题，修复 DF11G 驾驶室门无法被正确识别的问题（WillowKoishi）

移除内容:

- 回滚实验性 Fabric 移植尝试，移除临时引入的 `fabric.mod.json`、`kueyue.mixins.json`、`FreeWoodType` 及 Fabric 侧 Mixin 文件（Yjn024）

其他:

- 将 0.0.9 版本同步移植至 Minecraft 1.19.2（WillowKoishi）

---
### version 0.0.8-VIVIT d.79
##### 2022.11.24

添加方块（组）:

- DF11G 机车车头（使用 Create 渲染器渲染）、车棚 1／2／通用／「跨越」变体、散热风机／机械室通风／辅助风滤器三类车棚百叶扇、通用／「跨越」下厢板、通用／1／2 号／路徽中厢板、下／中百叶扇与设备间窗户（WillowKoishi）
- 实验性列车标识牌（WillowKoishi）

添加功能:

- 完善道口扩音器与 25G 登车梯功能（WillowKoishi）
- 新增「普速旅客车厢」与「机车组件」创造物品分类（WillowKoishi）

修复问题:

- 修复登车梯方块刷新异常、DF11G 车头车窗碰撞箱问题及行李 25T 透光窗贴图问题（WillowKoishi）

移除内容:

- 重做登车梯多状态模型时移除旧版 `ladder_25g_original.json` 单态方块模型（WillowKoishi）
- 调整 DF11G 转向架原型方案时移除实验性 `DF11GBogeyInstance` 类（WillowKoishi）
- 整理方块状态与物品模型时移除多余的 `carport_df11g_1.json` 方块状态及旧版 `df11g_front.json` 物品模型（WillowKoishi）

新增 / 修改美术资源:

- 添加 HXD3D 机车源模型与基础贴图资源（Radekemia Haruka）
- 调整 DF11G 部分贴图（WillowKoishi）

其他:

- 调整方块工具提示与中英文翻译，并依次推进 `0.0.7-Elly`、`0.0.7-Mugetsu`、`0.0.8-Alice`、`0.0.8-Yumeko`、`0.0.8-Shinki`、`0.0.8-VIVIT` 等开发版本迭代（WillowKoishi）

---
### version 0.0.7-Kurumi d.37
##### 2022.10.14

添加方块（组）:

- 道口扩音器（道口铃）（WillowKoishi）
- 原色 25G 登车梯（WillowKoishi）
- 东福绿 CR200J 拖车上厢板、车窗、下厢板与地板（WillowKoishi）

其他:

- 补全道口扩音器及 CR200J 拖车方块的中文翻译（WillowKoishi）

呕

---
### version 0.0.6-YumemiOkazaki d.32
##### 2022.10.9

添加方块（组）:

- 高阻绿 25G 标识线、高阻绿 25K 标识线、高阻绿 25 车厢窗户、高阻绿 25T 车厢裙板与侧裙板（WillowKoishi）

新增 / 修改美术资源:

- 调整原色 25T 与原色 25K 车厢窗户贴图（WillowKoishi）

囍报，全刷绿了

---
### version 0.0.6-YumemiOkazaki d.31
##### 2022.10.8

添加方块（组）:

- 日光灯、直盲道、点盲道（MegumiKasuga）
- 刷绿 25 系列车厢门、下厢板、下厢板 b、中厢板、上厢板、上厢板 b、地板，以及刷绿 25B 车厢标识线与窗户（WillowKoishi）

修改机制:

- 为日光灯补充发光效果（WillowKoishi）

新增 / 修改美术资源:

- 调整原色 25B 车厢下厢板、中厢板、上厢板、上厢板 b、窗户与车厢门贴图，并更新模组图标（WillowKoishi）

其他:

- 修复机械动力依赖配置（WillowKoishi）

蛤蛤，开始刷绿咯

---
### version 0.0.5-ChiyuriKitashirakawa d.20
##### 2022.9.24

添加方块（组）:

- 接触网系统：钢制接触网柱、混凝土接触网柱、接触网支架、悬吊接触网支架（MegumiKasuga）
- 地面系统：进站信号机、调车信号机、信号机柱、柱上信号机、禁止双弓标志牌、断标志牌、合标志牌（MegumiKasuga、WillowKoishi）

添加功能:

- 新增「接触网」与「地面系统」创造物品分类（MegumiKasuga）

修改名称:

- 规范部分方块译名并整理代码风格（WillowKoishi）

新增 / 修改美术资源:

- 调整部分方块的模型显示效果（WillowKoishi）

其他:

- 升级 Forge 至 40.1.60，引入 Create（机械动力）与 JEI 依赖，并开始探索 Minecraft 1.19 移植（WillowKoishi）

---
### version 0.0.4-RikakoAsakura d.18
##### 2022.9.23

添加方块（组）:

- 原色 BSP25T 车厢窗户、原色行李 25T 车厢上窗板（WillowKoishi）

新增 / 修改美术资源:

- 调整原色 25T 车厢裙板与侧裙板模型（WillowKoishi）

---
### version 0.0.3-KanaAnaberal d.16
##### 2022.9.21

添加方块（组）:

- 原色 25B 车厢上厢板 b、原色 25T 车厢上厢板 b、原色 25T 车厢下厢板 b（WillowKoishi）
- 原色 25B、25G、25K、25T 车厢地板（WillowKoishi）

新增 / 修改美术资源:

- 配合新增车厢地板，同步调整 25B、25G、25K、25T 四种车厢的下厢板模型与贴图（WillowKoishi）

为此调整了以上4种车厢的下厢板。

准备刷绿了（悲）

---
### version 0.0.3-KanaAnaberal d.10
##### 2022.9.16

添加方块（组）:

- 原色 25B 车厢下／中／上厢板、窗户与车厢门（WillowKoishi）
- 原色 25K 车厢下／中／上厢板、窗户、车厢门、腰线板与标识板（WillowKoishi）
- 原色 25T 车厢下／中／中侧／上厢板、窗户、车厢门、裙板与侧裙板（WillowKoishi）
- 25B/G/Z/K 车厢车棚、25T 车厢车棚（WillowKoishi）

移除内容:

- 清理 Forge 模板遗留文件 `CREDITS.txt`、`changelog.txt` 与旧图标 `kuayue.png`，并移除重复的车棚语言键 `block.kuayue_carport.25bgzk`、`block.kuayue_carport.25t`（WillowKoishi）

~~五提好时代要来力（喜）~~

另外，批量加板子真的累死人了啊

---
### version 0.0.2-Kotohime d.6
##### 2022.9.12

开始实装自己的服务器，大受好评（大嘘）

添加方块（组）:

- 原色 25G 车厢中厢板、上厢板、窗户与车厢门（WillowKoishi）
- 中国铁路路徽、黏土楼梯、平滑石英竖半砖、平滑石英竖 1/4 砖、平滑石英竖 1/8 砖与平滑石英半坡（WillowKoishi）

添加物品:

- 餐车 25T 物品图标（WillowKoishi）

移除内容:

- 删除初始 `README.txt` 文件并改用 `README.md`（WillowKoishi）

其他:

- 初始化项目仓库与结构体、餐饮两个创造物品分类（WillowKoishi）

---
### version 0.0.1-Ellen d.1
##### 2022.9.7

作为试水性的写了一些hello world

添加方块（组）:

- 原色 25G 车厢下厢板、受电弓与黏土台阶（WillowKoishi）

添加物品:

- 火车餐 A（WillowKoishi）

其他:

- 完成早期模组工程搭建与基础自定义方块、物品试水（WillowKoishi）
