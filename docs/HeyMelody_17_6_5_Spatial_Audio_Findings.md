# HeyMelody 17.6.5：空间音效、模式协议与头部跟踪

官方 APK、调用关系和中文资源于 2026-11-29 使用 DexSQL 核对；白名单另经 APK 内置配置与对应在线配置交叉检查。OppoPods 的适配已按研究结果实现；没有连接 Air5 Pro 实机，故本地代码验证不能代替该型号的运行时握手与音效回归。

## 研究样本与结论边界

- APK：用户提供的 `base(1).apk`。
- 包名：`com.heytap.headset`，版本 `17.6.5`，manifest versionCode `117006005`。
- APK SHA-256：`eacb314e092cfb6c2f075eee834498412255cadf184978f3dc16400f6e1dd5d4`。
- 下文的混淆类名与方法索引仅对应这个 APK；DexSQL `file_id=2` 对应 `classes3.dex`。

官方将三个问题分别处理：

1. **名称**：由 `function.spatialDescriptionType` 决定。
2. **页面有哪些模式**：由 `function.spatialTypes` 决定。
3. **如何控制**：先判断手机空间处理路径，否则根据耳机握手能力是否包含 `0x012A` 选择耳机后端。

因此，不能把“空间音效”直接等同于 `0x0403` 两态协议，也不能用 `spatialTypes` 是否包含 `2` 来选择传输协议。新耳机模式协议本身也可以只开放关闭、固定两档。

这份 HeyMelody 的 Air5 Pro 内置配置与本次在线返回均为 `[0,1]`，没有声明第三档。该证据能说明此渠道的配置，不能单独否定其他官方系统版本或固件的实机表现。

## 名称与模式是独立字段

`Lnc/h;->a(String,String)String`（method_idx `39396`）只读取 `getSpatialDescriptionType()` 来选择名称：

| spatialDescriptionType | 中文名称 | 字符串资源 |
| ---: | --- | --- |
| 1 | 空间音频 | `0x7f1209e4` |
| 2 | OPPO 空间音效 | `0x7f120a38` |
| 3 | OPPO 空间音频 | `0x7f1209e5` |
| 4 | 一加空间音效 | `0x7f120a39` |

这个方法不检查头部跟踪能力，也不选择控制命令。

`Lcom/oplus/melody/ui/component/detail/spatialaudio/c;->onViewCreated(View,Bundle)V`（`26549`）遍历白名单 `spatialTypes`，依次创建按钮：

| 值 | 按钮 | 条件 |
| ---: | --- | --- |
| 0 | 关闭 | 配置含 `0` |
| 1 | 固定 / 打开 | 配置含 `1`；手机空间路径或耳机新协议显示“固定”，否则显示“打开” |
| 2 | 头部跟踪 | 配置含 `2` |

没有 `2` 时，页面把描述替换为 `melody_ui_spatial_audio_description_not_headtracker`（`0x7f120a29`），移除头部跟踪措辞。没有发现这个页面自动补入第三档。

页面 `resZipConfig` 使用的 `Lnc/j;` 只提供 `m4aClosed`、`m4aFixed`、`m4aHeader`、对应 V2 及 MP4 等试听资源入口；它不是另一份模式列表。APK 中存在“头部跟踪”通用字符串或试听资源，本身不能证明某个型号开放此模式。

## 三条控制路径

后端选择入口是 `SpatialAudioItem.lambda$new$2(List)`（`26511`）。等价逻辑为：

```text
newHeadsetSpatial = runtimeCapabilities.contains(0x012A)

if SpatialUtils.isPhoneSupportSpatial(address):
    PhoneSpatialAudioVM
else if newHeadsetSpatial:
    HeadSetSpatialAudioVMV2
else:
    HeadSetSpatialAudioVM
```

| 后端 | 设置行为 | 模式来源与限制 |
| --- | --- | --- |
| `HeadSetSpatialAudioVM` | `0x0403 [0x1B, enabled]` | `h()` 只处理 `0`、`1` |
| `HeadSetSpatialAudioVMV2` | `0x0422 [type]` | 直接传模式值；页面仍按白名单限制可选项 |
| `PhoneSpatialAudioVM` | 调用手机音频服务设置空间处理、tracker 和跟踪模式 | 依赖手机系统能力与实际 tracker 状态 |

耳机新后端没有因名称叫“空间音效”而使用另外一套头部跟踪包；其头部跟踪模式仍是 `0x0422 [02]`。是否可以对 Air5 Pro 发送此值，仍需该机实际能力与模式配置支持。

### 耳机模式协议

已核对的调用链：

```text
HeadSetSpatialAudioVMV2.h(type, address)              # 26483
  -> earphone.O.u0(type, address)                    # 22001
  -> HeadsetCoreService.U0(type, address)            # 14677
     检查远端能力是否支持 0x0422
     payload = 一个字节的 type
     发送 0x0422
```

查询方法 `commands.m.p(address)`（`14915`）检查远端是否支持 `0x012A`，随后以空 payload 发送 `0x012A`。相关包：

- `0x012A` / `0x812A`：查询 / 返回耳机空间模式。
- `0x0422` / `0x8422`：设置模式 / 返回设置结果。
- `0x0510`：耳机主动报告模式。

旧后端 `HeadSetSpatialAudioVM.h()`（`26479`）调用 `O.H0(feature=0x1B, enabled, address)`，经 `O.I0()`（`21891`）进入 `0x0403` 通用功能开关。

### 实时能力来自握手位图

`commands.m.G(address,packet)`（`14891`）解析 `0x0100` 查询的能力响应：

1. 检查 payload 第一个字节的 status，非零则失败。
2. 从后续位图按低位到高位遍历。
3. 用 `Li8/a;->a:[[I` 的映射表将每个置位展开为支持的命令集合。
4. 按设备地址保存该集合。

`Li8/a;-><clinit>()V`（`34655`）中，同一个能力位同时映射到 `[0x0422,0x012A]`。按该版本映射表的零基索引，该项为第 `47` 位。它证明设备支持查询、设置模式这组命令，不等于设备一定开放模式 `2`。

同表的 `0xEF03`、`0xEF04` 是能力集合中的标记，不是本次观察到的空间模式设置包。`Leb/H;->f(...)Z`（`33907`）用它们辅助判断入口，其中含 `0xEF04` 的手机路径分支记录 `do not support imu`。不应把这些标记直接当作三档模式值。

### 手机系统空间处理

`LMa/D;->c(String)Z`（`4653`）有明确包名判断：

```text
com.heytap.headset
  -> "isPhoneSupportSpatial, hey melody do not support phone spatial"
  -> false
```

因此，这个 APK 中虽存在手机后端代码，HeyMelody 包自身不会通过上述入口选择它。其他系统版本还需满足 Android 版本、Spatializer 支持和 `spatialEarphoneFirst` 等条件。

`PhoneSpatialAudioVM.h()`（`26492`）调用的手机接口包括：

```text
OPLUS_AUDIO_SET_SPATIALIZER_AUDIO;setEnabled;<bool>
OPLUS_AUDIO_SET_SPATIALIZER_AUDIO;setHeadTrackerEnabled;<bool>;<address>
OPLUS_AUDIO_SET_SPATIALIZER_AUDIO;setDesiredHeadTrackingMode;<mode>
```

固定模式关闭 tracker 并设置 desired mode `-1`；头部跟踪开启 tracker 并设置 desired mode `1`。其 `f(address)`（`26490`）还查询 `getHasHeadTracker`，并有 LE Audio / HOGP 兼容分支。

这个后端调用的 `O.C0(type,address)`（`21874`）只更新 repository 中的 `phoneSpatialType` 并返回结果，没有在该方法发送耳机设置包。不能据此把手机空间处理也归为 `0x0422`。

OppoPods 的 HyperOS MiLink 适配当前只是把菜单操作转成耳机指令，没有实现上述 OPPO 手机音频服务路径。仅增加菜单选项无法复现手机端的空间渲染和 tracker 集成。

## Air5 Pro 配置交叉检查

APK 内置 `res/30.json` 解密后 SHA-256：`0ef07d3361d4ae3e4bf1e5f6aea5a07ca010af57b6630588fc1f532ae13cc8b9`。`compatWhiteList` 有 85 项。

本次在线查询使用该 APK 的 application meta-data `versionCode=17006004`、Android 渠道 `2`。返回文件 `hey-17.6-1012.headset`，元数据 version `2610120001`，内容 `compatVersionCode=117006008`，240486 字节；内容 SHA-256 为 `b5e02a2df4da4c4510857a7ade8423e158abcad2291108247cecfb10847ec0e3`。

内置与本次在线返回的以下字段一致：

| 型号 | 产品 ID | spatialTypes | spatialDescriptionType | spatialHiResMutex |
| --- | --- | --- | ---: | ---: |
| OPPO Enco Air5 Pro | `06C410` | `[0,1]` | 2 | 1 |
| OPPO Enco X3 | `067410` | `[0,1,2]` | 1 | 1 |
| OPPO Enco X4 | `06EC10` | `[0,1,2]` | 1 | 1 |

该结果没有显示“HeyMelody 在线配置已为 Air5 Pro 增加头部跟踪”。如果用户在官方页面看到第三档，需对照实际应用包名、版本、产品 ID、该渠道配置，以及耳机返回的 `0x8100` 能力和模式状态。其他系统版配置不在本次样本内。

## 与 OppoPods 的具体差异

| 项目 | 官方逻辑 | 当前项目 |
| --- | --- | --- |
| 名称 | 读取 descriptionType | UI 标签按项目文案与能力配置显示；不用于判断协议 |
| 模式 | 白名单 `spatialTypes` 决定可见模式 | `spatialTypes` 决定项目能力档位；Air5 Pro 配置 `[0,1]`，不声明头部跟踪入口 |
| 握手能力 | 解析并按地址保存 `0x8100` 位图 | 解析位 47；此位映射 `0x012A` 和 `0x0422`，用于新/旧空间控制后端选择 |
| 模式回读 | 查询 `0x012A` 并读取状态与类型 | 支持发送 `0x012A`，解析 `0x812A` 的状态和模式；也接收 `0x0510` 上报 |
| 设置协议 | 新后端使用 `0x0422`；旧后端使用 feature `0x1B` | 同样依运行时能力选择；空间音效 UI 的开/关状态和模式 UI 分开同步 |
| 手机处理 | 独立后端与 tracker 检查 | 尚无对应手机空间处理 / tracker 后端 |
| MiLink 原生卡片 | HeyMelody 页面依据配置生成可选档位 | 按设备 profile 控制能力，并在 `HeadSetsDetail` 最终状态刷新后隐藏不支持设备的原生卡片 |

相关项目位置：

- `DeviceCapabilities.kt`：`hasSpatialAudio` / `hasSpatialSound` 说明白名单提供的 UI 类型，不再代表空间控制协议。
- `RfcommController.kt`：按 `0x8100` 位 47 选择控制包，并在支持时查询模式；连接不同设备时清空运行时能力状态。
- `Packets.kt`：解析 `0x8100` 能力位、`0x812A` 模式回读，并生成 `0x012A`、`0x0422` 与旧 feature 开关包。
- `MiLinkServiceHook.kt`：以蓝牙地址缓存 profile，在 `HeadSetsDetail` 刷新后同步原生卡片可见性；不再篡改通用 `headset_switch_state`。

官方失败恢复证据是 `LRa/l;->invoke(Object)Object`（`5685`）和 `LIc/X0;->apply(Object)Object`（`3892`）：前者检查 `setCommandStatus`，非成功时恢复请求前模式；后者处理异常并恢复旧值。OppoPods 目前仍以乐观 UI 更新为主，设置失败回滚行为与官方实现不同。

## 验证范围与剩余差异

名称、白名单可选模式、耳机控制协议和手机空间后端在实现中保持独立。Air5 Pro 当前白名单仍为 `[0,1]`，所以不因“空间音效”名称而添加头部跟踪菜单；设备若在运行时握手中声明 bit 47，空间音效开关就使用新模式协议的 `OFF/FIXED`，否则回退到 feature `0x1B`。这解决了 UI 名称与控制协议被错误绑定的问题。

Air5 Pro 实机尚未连接验证，当前用户设备缓存中也没有该型号记录。因此，bit 47 的真实值、`0x812A` 回读、设置 ACK 和最终硬件状态仍需 Air5 Pro 实机闭环验证。项目也尚未实现 HeyMelody 手机空间处理后端；若目标系统在互联卡片中展示手机 tracker 控制，当前 MiLink 转发仍只是耳机指令适配。
