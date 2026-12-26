# 创造目录中的物品栏背景

在现有 `creative_catalog/items/*.json` 的物品条目中添加可选配置：

```json
"gui_background": {
  "texture": "hexie:textures/gui/item_backgrounds/elite_new.png",
  "frames": 10,
  "frame_time": 4
}
```

素材为纵向序列图，每帧固定 16×16，整图尺寸为 `16 × (16 * frames)`。
`frame_time` 单位为 50 ms；上述配置为 5 FPS、2 秒循环，共 10 帧。
播放使用客户端单调时钟，不依赖世界 tick；所有槽位同步播放，不因滚动或移入另一个槽位重置。
贴图目录为 `assets/<namespace>/textures/gui/item_backgrounds/`；采用原生像素采样，无帧插值。

`mergeCreativeCatalog` 会保留配置并校验数值、PNG 尺寸、贴图存在性及同一物品的背景冲突。
同一物品可以挂在多个分类，只需在其中一条声明背景；多处显式声明时必须相同。
`when_mod_loaded` 仍然有效。背景按物品 ID 查询，不依赖分类、物品来源或物品组件。
去掉该物品所有条目中的 `gui_background`，重新构建并启动，即可关闭该物品的标记。
客户端资源重载可更新贴图；目录配置仍沿用原有构建期合并、启动时加载方式。

覆盖普通背包、创造栏及搜索、容器槽位、常驻快捷栏和副手槽位。
CarriageFlow 隐藏槽与横幅空槽不绘制。快捷栏隐藏时背景一起隐藏。
鼠标携带图标、工具提示插图、侧栏导航图标、手持模型、掉落物和世界方块不调用本绘制器。
背景不写入 ItemStack，不增加物品层或模型贴图。

金色背景 `elite_new.png` 当前启用：

- `hexie:window_sticker`：随心贴 · 万象车窗
- `hexie:custom_sticker`：随心贴 · 图片贴花
- `hexie:free_place`：随心放 · 硬座
- `hexie:free_place_soft_seat`：随心放 · 软座

`elite_new.png` 根据用户提供的金色几何品质底图参考，通过 imagegen 生成十帧原稿，
提取各帧后以最近邻采样整理为游戏所需的 16×160 序列图。

紫色背景 `purple_new.png` 当前启用：

- `hexie:harmony_wrench`：和谐扳手
- `hexie:itrains`：iTrains

紫色背景同样通过 imagegen 根据用户的紫色、冰蓝色几何切面参考生成，
以最近邻采样整理为 16×160 序列图，10 帧、5 FPS、2 秒循环；显示范围与金色背景相同。

蓝色背景 `blue_new.png` 当前启用：

- `hexie:carriage25g_ac_kld29`：KLD29 空调随心贴
- `hexie:carriage25g_ac_kld40`：KLD40 空调随心贴
- `hexie:carriage25b_roof_vent_a`、`hexie:carriage25b_roof_vent_b`、`hexie:carriage25b_roof_vent_c`：随心放 · 车顶通风管 A、B、C 型

蓝色背景通过 imagegen 根据用户的浅蓝色、冰蓝色几何切面参考生成，
以最近邻采样整理为 16×160 序列图，10 帧、5 FPS、2 秒循环；显示范围与其他背景相同。
