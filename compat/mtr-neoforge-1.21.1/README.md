# MTR 车厂自动运营接口

本模块提供服务端绑定接口。选择 MTR 时刻表来源或将列车停到停车轨上，都不会自动创建绑定。已有存档中的绑定和运行进度继续生效。

联调环境为 Minecraft 1.21.1、NeoForge 和 Minecraft Transit Railway 4.1.0-beta.2（9SDO8rYc）。

## 方块接入

在服务端主线程使用方块所在的 `ServerLevel`，由调用方验证交互权限和目标列车。接口只读写该维度的绑定。方块可以直接用列车 UUID 绑定车下的停车轨，也可以明确指定停车轨的 `long` 型 ID。两种方式都会重新检查停车位置。

```java
import willow.train.hexie.compat.mtr.automation.MtrTrainBinding;

// 在方块确认启用自动运营时调用一次
var result = MtrTrainBinding.bind(level, trainId, MtrTrainBinding.Side.LEFT);
if (result == MtrTrainBinding.Result.SUCCESS) {
    var status = MtrTrainBinding.status(level, trainId).orElseThrow();
    // status.binding().sidingId() 可用于方块显示和选中停车轨
}
```

| 方法 | 用途 |
| --- | --- |
| `trains(level)` | 获取本维度 MTR 轨道上和谐列车的 UUID、名称、中心坐标和停车状态 |
| `sidings(level)` | 获取停车轨、所属车厂、占用者和不可用原因。外层 Optional 为空表示尚未同步，空列表表示当前没有停车轨 |
| `bind(level, trainId, side)` | 通过整列车所在的停车轨绑定 |
| `bind(level, trainId, sidingId, side)` | 校验指定的停车轨并绑定 |
| `bindCarriage(level, carriageId, side)` | 将当前停车轨的任务绑定到指定车厢 |
| `bindCarriage(level, carriageId, sidingId, side)` | 校验指定停车轨后将任务绑定到车厢 |
| `bindings(level)` | 获取已保存的绑定快照，包含暂未恢复运行的列车 |
| `status(level, trainId)` | 获取绑定、运行阶段和显示文字。没有绑定时返回空 Optional |
| `unbind(level, trainId)` | 停稳后解除绑定并释放停车轨。列车已删除时仍可清理绑定 |
| `unbindCarriage(level, carriageId)` | 精确解除某节车厢的绑定，包括暂未取得执行权的车厢 |

绑定和解绑返回 `Result` 枚举。方块逻辑可按 `Status.phase()` 区分等待、手动接管、运行、信号限制、停站、关门和异常停车。显示文字 `detail()` 仅供界面使用。

## 运营约定

- MTR 车厂需有已生成的可用交路和班次。停车轨需为自动模式、空编组且无 MTR 原生列车。每条停车轨限一列和谐车，只响应分配给该轨的班次。
- 开门侧按行进方向计算，整条交路共用 `LEFT`、`RIGHT`、`BOTH` 或 `NONE`。只控制和谐客室车门。
- `bind` 优先使用当前取得执行权的车厢。没有车厢配置时沿用列车 UUID。启用 MTR 调度后，若取得执行权的车厢尚未绑定，旧列车任务及进度会转交给它。
- 车厢绑定随拆分和重联保留。`Binding.carriageId()` 为空表示旧式列车绑定。多个已绑定车厢重联时，仅取得执行权且启用 `mtr` 时刻表的车厢可调度。没有唯一绑定时，可从 `bindings(level)` 选定车厢，再用 `unbindCarriage` 解除。
- 信号来源与时刻表来源独立。仅选用 `mtr` 信号时，仍提供色块状态和轨道限速。停用 MTR 信号后，不再为前方色块申请预约，列车实际占用仍会同步。
- 有驾驶台时需启用详细驾驶台的自动模式并解除制动。手动接管或停用驾驶台会暂停调度。无驾驶台列车可由已有绑定调度。
- 绑定和进度由服务端保存在 `hexie_mtr_trains`。方块无需重复保存调度进度。停车轨与折返轨须足够长，折返分岔建议用双向轨。
