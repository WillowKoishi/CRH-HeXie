# 车型包开发指南 · 传统车窗的乘客视角

## 玩家操作

双手空空，在车窗玻璃区域短按右键靠窗。升降窗已打开且净空够大时，短按可直接探头。长按右键达到 180 毫秒时，对支持开关的车窗执行一次原有方块操作。工具、车体标识和非窗洞区域仍走原有交互。

探头时按画面中窗外所在一侧的移动键伸出，另一侧缩回到靠窗位置。右键或潜行键退出。坐姿下松开潜行键，待镜头回收后再次按下才离座。驾驶席禁用乘客视角。

## 为车型声明车窗

在车型包的 `RollingStockPack.windowProfile(String blockPath)` 中为已注册的方块提供 `WindowProfile`。没有玻璃的部件返回 `null`。注册表按完整方块 ID 查询，多个涂装可以共用同一份几何定义。

```java
@Override
public WindowProfile windowProfile(String blockPath) {
    return switch (blockPath) {
        case "example_fixed" -> WindowProfile.fixed(8, 8, 16, 14, 14, 1, 2, Mirror.NONE);
        case "example_lift" -> new WindowProfile(0, 8, 16, 14, 14, 1, 2, Mirror.HALF, true, 6, 0, 0);
        default -> null;
    };
}
```

示例中的 `Mirror` 为 `WindowProfile.Mirror`。所有几何值以 1/16 格为单位。取方块状态 `facing=north` 经过模型变换后的坐标，原点为主方块的最小坐标角。不要直接照搬尚未应用 blockstate 旋转的模型坐标。

| 字段 | 含义 |
| --- | --- |
| x, y, z | 净窗洞中心，允许超出主方块。跨两格宽窗的 x 通常为 0 或 16 |
| width, height, radius | 扣除窗框后的宽、高、圆角半径。只在该区域接管右键 |
| thickness | 窗框总厚度，以玻璃中心为基准 |
| mirror | NONE 固定。HALF 在 half=top 时翻转。HINGE 在 hinge=right 时翻转。翻转后 x 变为 16−x |
| operable | 是否用长按调用原有开关交互。方块本身须实现开关和状态同步 |
| opening | 开启后的净空高度。下沿向上为正，上沿向下为负。有护栏、内翻窗扇或永久封闭时填 0 |
| closedReach, openReach | 关窗、开窗时五金或窗扇从玻璃向一侧突出的最远距离。沿 facing 为正，反向为负 |

`WindowProfile.resolve` 读取主方块的朝向、镜像和 open 状态，兼容旧版 mirror 开关。仅声明开度不会改变方块的真实碰撞。当前探头要求净宽至少 0.40 格、净高至少 0.32 格，另外检查圆角、玩家距离和窗外障碍。

## 模块与扩展

- 车型包保存预制模型尺寸。未来配置加载器可将资源转换为同一份 `WindowProfile`，通过车型包注册。当前版本尚未实现外部 JSON 加载或热重载。
- Host 的 `PackPassengerWindow` 只细化现有拾取结果，解析多方块主件。静态窗用原版方块交互，列车窗沿用已有交互消息。与随心窗重叠时优先处理随心窗。
- `PassengerWindow` 交付可刷新的只读几何快照。Core 的 `WindowLeanPath` 解算路径，Consist 的 `WindowLeanCamera` 负责跟随、遮挡检查及退出。随心窗继续由 `StickerPassengerWindow` 提供实际裁切边界。
- 新增不同的开合机制或非矩形净空时，可实现新的 `PassengerWindow` 并提供 `clear` 检查。车窗消失时 `refresh` 返回 null，几何未改变时返回原快照。

## 回归检查

运行 `gradlew.bat --offline :core:windowChecks :platforms:neoforge-1.21.1:windowDragChecks`。新增车型时，在 `WindowProfileChecks` 中加入实测窗洞中心与开口断言。

游戏内还需从车厢两侧分别验证静态和运行中的列车。重点检查镜像宽窗的两半、CRH 跨两格高的车厢板上半段、坐姿靠窗、探头时由另一名玩家关窗、旁车经过，以及长按只切换一次。
