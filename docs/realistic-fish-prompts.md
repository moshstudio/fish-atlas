# 真实鱼类模型 · 提示词包（fish-atlas）

面向「能力一般、会瞎改、爱一次性重写」的模型使用。每条提示词都已把上下文、公式、验收标准写全，可以单独开一次对话直接粘贴。

---

## 0. 现状诊断（先看清丑在哪）

实测结论（不是审美判断，是可量化的错误）：

| # | 问题 | 证据 | 后果 |
|---|---|---|---|
| 1 | 体型比例失真 | 鲫鱼体深 68%、鳜鱼 73%、小丑鱼 84%、金鱼 91%（真实值 42%/32%/47%/52%） | 一眼假：圆滚滚的气球，不是鱼 |
| 2 | 截面是纯椭圆 | `y=sinθ·halfH, z=cosθ·halfW` | 没有背脊收窄、没有平腹、没有侧扁感，塑料管感 |
| 3 | 剖面关键点用线性插值 | `sample()` 是 `lerp` 折线 | 体侧有折痕，高光出现光带断裂 |
| 4 | 没有头部解剖 | 吻端是一个锥形收口 `nose` 顶点，无口、无唇、无鳃盖、无鼻孔 | 像棒槌；Focus.Head 下完全穿帮 |
| 5 | 眼睛是外贴球 | `addSphere` 直接摆在体表外 | 乐高感，侧看悬空 |
| 6 | 鳍是单层三角扇 | `addFan` / `addFork` 各 1~2 个三角形，`lockNormal` 平面 | 纸片，一转动就穿帮；没有鳍条、没有鳍膜 |
| 7 | 牙齿式游动 | 顶点着色器 `p.z += sin(u*10 - t*3.4)`，`smoothstep(0.02,0.62,u)` 硬截断 | 身体像被剪断平移，不是脊椎式弯曲 |
| 8 | 光照是单光源 + 常数环境光 | `uMetal` 单参数、无菲涅尔（除鳞片分支）、无背景 | 干瘪、发灰、像 2005 年的 demo |
| 9 | 牙鲆永远看不清 | `flat` 分支把厚度放 Y、轮廓放 Z，而默认相机 yaw=90° 正对侧视 | 带鱼般的一条细缝 |

另外：`uScaleMode` 只对 `id == "carp"` 开启复杂鳞片，其余 18 种鱼用的是 `fract` 格子假鳞。

---

## 1. 使用方式

1. **一条提示词 = 一次对话 = 一个提交**。不要连发两条。
2. 每次粘贴时，都要把第 2 节的「通用约束」一起粘在最前面。
3. 顺序必须从 1 到 8。后面几条依赖前面引入的字段（`headRatio`、`depthRatio` 等）。
4. 每条做完，先按该条的「验收」自己看，再看是否通过 `./gradlew :app:testDebugUnitTest`。
5. 模型答完先让它输出「改了哪些文件 + 自查数字」。数字对不上就不要继续。
6. 编译报错时**只贴报错原文**，让它修，不要重发整条提示词。

顺序与依赖：

```
P1 剖面与比例 ──> P2 截面形状 ──> P3 头部与眼 ──> P4 鳍
                                        │
                                        └──> P5 游动形变 ──> P6 材质着色 ──> P7 背景与相机 ──> P8 逐物种校准
```

---

## 2. 通用约束（每条提示词前面都粘上这一段）

```
【工程约束 · 必须遵守，违反即失败】

项目：Android 应用 fish-atlas，Kotlin + Jetpack Compose + OpenGL ES 3.0，
      工作目录就是仓库根目录。鱼类模型全部由代码程序化生成，没有外部资产。

改动范围
- 只允许修改本次任务点名的文件；其他文件一律不动。
- 禁止新增任何 Gradle 依赖、禁止引入图片/模型/纹理文件、禁止联网下载资源。
- 不要一次性重写整个文件；用最小改动完成本次任务。

不可破坏的公共契约
- buildFishMesh(species: FishSpecies): FishMesh 的函数签名不变。
- FishMesh(vertices: FloatArray, bodyIndices: IntArray, finIndices: IntArray) 的前三个构造参数顺序不变；
  允许在末尾追加「带默认值」的新字段。
- 顶点布局 STRIDE = 9，不得增删分量：
    [0..2] 位置 xyz   [3..5] 法线 xyz   [6] u   [7] v   [8] part
- 坐标系：+X 指向鱼头（吻端在 x = +length*0.5），+Y 背侧向上，+Z 鱼体右侧。
- UV 语义：u = 沿体轴，0 在尾柄、1 在吻端；v = 环向，0 与 1 都在右侧体侧中线，
  v=0.25 背中线，v=0.5 左侧体侧中线，v=0.75 腹中线。
- part 编码的整数部分语义固定，不得改数字含义：
    0 身体（含头部、鳃盖）
    1 鳍（背鳍 / 臀鳍 / 尾鳍 / 脂鳍 / 腹鳍）
    2 胸鳍（顶点着色器里有专门的拍动分支：1.5 < part < 2.5）
    3 眼球（巩膜 / 虹膜）
    4 瞳孔
    5 口须
  本次任务若需要新增类别，只能用 6 及以上的整数，并同步在片元着色器里加分支。
- Shape / FishSpecies 数据类只允许追加「带默认值」的新字段；
  禁止改名、禁止改已有字段的类型和语义，FishCatalog.kt 里 19 条数据全部依赖它们。

交付纪律
- 完成后运行 ./gradlew :app:testDebugUnitTest，必须通过。
- app/src/test 下已有测试不得修改。测试断言顶点数 > 200、索引合法、无 NaN、±Z 极值法线朝外。
- 回复格式固定三部分：
   (1) 改动的文件与函数清单；
   (2) 关键代码；
   (3) 自查：逐条给出你验证过的具体数值或条件（禁止出现「看起来更真实了」这类主观描述）。
```

---

## 3. 提示词 1 —— 体型剖面与比例

```
【任务】把鱼类身体的纵向剖面从「线性折线」改成「平滑曲线」，并引入真实比例控制。

只修改两个文件：
  app/src/main/java/com/mosstudio/fishatlas/render/FishMesh.kt
  app/src/main/java/com/mosstudio/fishatlas/data/FishSpecies.kt（只允许追加带默认值的字段）

一、平滑插值
FishMesh.kt 里的 sample(keys, values, t) 目前是折线线性插值，剖面有折痕。
改成单调三次 Hermite 插值（Fritsch–Carlson 限幅的 Catmull-Rom）：
- 切线 m[i] 用中心差分，端点用单侧差分；
- 若相邻段斜率异号或为零，把 m[i] 置 0（限幅，防止过冲）；
- 插值结果不得为负；任何情况下 output >= 0.02f。
注意：buildFishMesh 里所有用 sample() 的地方（BODY_H / BODY_W / ROUND_H / EEL_H / TUNA_H）都要走新实现。

二、关键点加密
把 BODY_H、BODY_W、ROUND_H、EEL_H、TUNA_H 从 8 个点扩到至少 14 个点，
新增的点用来说明真实轮廓：尾柄最细处、臀鳍起点、体最高点、背鳍起点、头后肩部、吻端收窄。
最高点位置落在 t ≈ 0.55~0.62（尾柄为 0，吻端为 1）。

三、比例归一化（关键）
目前的 height / width 参数是半高、半宽，但各鱼种的实际体深差别极大。
在 buildFishMesh 里加一步归一化：
- 先按现有 envelope 求出 maxHalfHeight 与 maxHalfWidth；
- 目标体深比 depthRatio = 2 * maxHalfHeight / length；
- Shape 新增字段（带默认值）：
    val depthRatio: Float = 0f,      // 0 表示不启用归一化，保持向后兼容
    val widthRatio: Float = 0f,      // 最大半宽 / 最大半高，0 表示不启用
    val headRatio: Float = 0.26f,    // 头长 / 体长
- 若 depthRatio > 0：整体缩放 height envelope，使 depthRatio 精确成立（误差 < 1e-4）。
- 若 widthRatio > 0：整体缩放 width envelope，使 maxHalfWidth / maxHalfHeight == widthRatio。
- 归一化必须在任何鳍、眼、须的定位之前完成，保证它们跟着缩放。

四、尾柄
尾柄（u ∈ [0, 0.06]）半高按尾型强制收窄，peduncleRatio：
  Forked / Lunate = 0.20，Emarginate = 0.30，Rounded = 0.34，Double = 0.30，Whip = 0.10
含义：peduncleHalfHeight = peduncleRatio * maxHalfHeight。
在 u ∈ [0, 0.09] 之间用 smoothstep 过渡，不允许硬边。

五、分辨率
slices 52 -> 72，radial 22 -> 28。并把切片在 u 上非均匀分布：
头部（u > 0.78）与尾柄（u < 0.12）各占约 25% 的切片数，其余均分。
实现方式：写一个 u -> 归一化弧长的 warp 函数，切片仍然等距采样 warp(i/slices)。

【验收】
1. 回复里给出 19 个鱼种各自的 depthRatio 实测值（启用归一化后应等于设定值）。
2. 相邻切片的半高相对变化最大不超过 6%（说明无折痕）。
3. 每种鱼的尾柄半高 / 最大半高，与上面 peduncleRatio 的误差 < 2%。
4. ./gradlew :app:testDebugUnitTest 通过。
```

---

## 4. 提示词 2 —— 截面形状（背脊、平腹、侧扁）

```
【任务】把身体横截面从纯椭圆改成真实的鱼体截面：背脊收窄、腹部扁平、侧扁度可控。

只修改 app/src/main/java/com/mosstudio/fishatlas/render/FishMesh.kt。

现状：截面在 buildFishMesh 的 for 循环里用
  y = sin(angle) * halfH,  z = cos(angle) * halfW
即一个椭圆。这是"塑料管感"的主因。

改成下面的超椭圆 + 非对称收缩。定义 θ = angle（0 = 右侧体侧，π/2 = 背中线，
π = 左侧体侧，3π/2 = 腹中线），s = sin θ，c = cos θ：

  // 1) 超椭圆指数：越侧扁，越接近"跑道形"而不是椭圆
  float flatness = clamp(1.0 - widthRatio, 0.0, 1.0);        // widthRatio 见 Shape 新字段
  float n = 2.0 + 1.5 * flatness;                            // 2.0 圆  ~  3.5 极扁
  float e = 2.0 / n;
  float sy = sign(s) * pow(abs(s), e);
  float sz = sign(c) * pow(abs(c), e);

  // 2) 背侧收窄：越靠背中线越窄，形成背脊（dorsal keel）
  float pinch = 1.0 - kPinch * pow(max(s, 0.0), 1.5);        // kPinch = 0.35

  // 3) 背脊顶端再压一道窄脊
  pinch *= mix(1.0, 0.72, smoothstep(0.90, 1.0, s));

  // 4) 腹部：略宽但更扁平（腹面是平的，不是圆的）
  float belly = 1.0 + 0.10 * pow(max(-s, 0.0), 1.6);
  float bellyFlat = mix(1.0, 0.86, smoothstep(0.0, 0.7, -s));

  y = sy * halfH * bellyFlat;
  z = sz * halfW * pinch * belly;

要求：
- 必须保证 v 方向的接缝仍然封闭：θ=0 与 θ=2π 是同一个点，seam 顶点逻辑保持不变。
- 必须保证法线仍然朝外，测试里的 ±Z 极值法线断言不许被打破。
- 计算乘法时必须考虑 z 可能在 θ=π 处为负，pow 只能用 abs 后再乘 sign。
- 腹鳍、胸鳍、眼睛、须的挂点位置不受影响（它们用 halfExtents 采样，会自动跟着变）。

同时修一个真实错误：flat == true（牙鲆）分支里
  return height * (0.42f + 0.58f * disk) to width * disk
把「厚度」放在了 Y、「轮廓」放在了 Z，导致默认相机（yaw = 90°，正对侧面）只能看到一条细边。
改成轮廓在 XZ、厚度在 Y 保持不变（这是水底侧卧的正确姿态），但在 Shape 里追加
  val flatEyeSide: Float = 1f
表示眼睛打在 Z 的正侧还是负侧（牙鲆双眼都在 +Z 侧），后续提示词会用到。

【验收】
回复里给出 θ = 0 / π/2 / π / 3π/2 四处的 (y/halfH, z/halfW) 实测值，需满足：
  θ=0      → z/halfW ≈ 1.00
  θ=π/2    → y/halfH ≈ 1.00 且 z/halfW ≤ 0.72
  θ=π      → z/halfW ≈ -1.00
  θ=3π/2   → y/halfH ≈ 0.80（腹面压扁）且 z/halfW ≈ 0
并说明截面积相对原椭圆的比值（用于确认没有把鱼改瘦）。
```

---

## 5. 提示词 3 —— 头部、口、鳃盖、眼、鼻孔

```
【任务】给鱼加上真实的头部解剖：口、唇、鳃盖、鼻孔，并把外贴的眼睛改成半嵌眼窝。

修改文件：
  app/src/main/java/com/mosstudio/fishatlas/render/FishMesh.kt
  app/src/main/java/com/mosstudio/fishatlas/data/FishSpecies.kt（只追加带默认值的字段）

现状：吻端是一个单点 cone cap（nose），眼睛是 addSphere 直接摆在体表外的球。
Focus.Head 相机距离只有 1.15，这些穿帮全部可见。

一、头部分区
设 headRatio（已有字段）。头部为 u ∈ [1 - headRatio, 1]。
把头部 30% 的切片密度集中在吻端前 15%（配合提示词 1 的 warp）。
在 u = 1 - headRatio 处形成"肩"，该处半高比躯干最大值小 4%（形成颈部的轻微收腰）。

二、口（不再是尖锥）
Shape 新增字段（带默认值）：
  val mouthType: Int = 0        // 0 端位、1 上位（朝上）、2 下位（朝下）、3 上位带颌突
  val mouthRadius: Float = 0.28f  // 口裂半径 / 该处半高
  val lipThickness: Float = 0.02f // 相对 length
做法：
- 最前端 u=1 的切片不再收成一个点，而是一个闭合的小圆环：半径 = mouthRadius * halfH(u=1)。
- 从这个环向内推，生成一段"唇"（part = 7 新增类别），沿法线方向内卷 1.5 倍 lipThickness，
  唇的顶点 u 记为 1.0 保持游动相位一致。
- 唇再往内收成一个小而深的漏斗（part = 6，口腔内壁），深度 = 0.6 * mouthRadius * halfH，
  最内侧用一个中心点封口。口腔内壁不参与背腹渐变着色（片元里直接给暗色）。
- mouthType 决定这个环法向的朝向：0 水平，1 向上倾斜 22°，2 向下倾斜 18°，
  3 在上颌再加一个向前突的小楔形（颌突，part = 0 沿用身体）。

三、鳃盖（operculum）
不改拓扑，只做几何位移，避免破面：
- 定义一个弧线段：u_g = 1 - headRatio，从背侧 v ≈ 0.18 绕到腹侧 v ≈ 0.82 的一条弧。
- 对该区间内的体表顶点，沿法线外推：
    ridge = 0.014 * shape.length * gauss(角度距离, sigma = 0.22 * 弧长)
- 在弧线后缘（朝尾的一侧）7% 范围内，沿法线内推 0.35 * ridge，形成鳃盖后缘的沟。
- 位移必须作用在最终网格顶点上，且位移后要重算法线（不要用位移前的法线）。

四、眼（改为半嵌眼窝 + 角膜层）
替换现有 addEyes：
- 眼中心：u_eye = 1 - 0.55 * headRatio，位于背侧偏上（v 对应 y ≈ +0.35 * halfH）。
- 眼窝：以眼中心为球心、半径 R_socket = 1.35 * R_eye 的范围，把体表顶点沿法线内推
  0.4 * R_eye，用 smoothstep 从边缘过渡到中心，避免硬边。
- 眼球分三层，全部用现有 addSphere：
    part 3 巩膜：半径 R_eye，球心内推 0.55 * R_eye，颜色偏亮（片元已有分支）
    part 3 角膜：半径 1.04 * R_eye 的半球壳，只保留朝向体外的一半，覆盖巩膜
    part 4 瞳孔：半径 0.42 * R_eye，贴在外侧，法线朝外
- R_eye = shape.eyeScale * 0.055 * shape.length，并随该处半高微调（半高越大眼越大）。
- eyesOnTop == true 的鱼（比目鱼）两只眼都放在 +Z 侧，位置由 flatEyeSide 决定；
  其它鱼左右各一，y/z 互为镜像，误差 < 1e-5。

五、鼻孔
吻端背侧、u ≈ 1 - 0.18 * headRatio 处，左右各一个半球形凹：半径 0.006 * length，
深度 0.6 倍半径。只是几何凹陷，不新增 part。

【验收】
1. 回复里给出：每种鱼的口裂半径 / 该处半高、唇厚度、R_eye / length 的实测值。
2. 从 u=1 沿轴往回 5% 长度，截面半高从 0 单调增大到某值（说明口是开孔不是尖锥）。
3. 左右眼中心坐标关于 z=0 严格互为相反数（flatEyeSide 的鱼除外）。
4. 眼球球心到最近体表顶点的距离小于 0.1 * R_eye（说明是半嵌，不是悬空）。
5. 鳃盖位移后的法线与位移前夹角 < 25°（说明重建了法线，没有面包屑）。
6. ./gradlew :app:testDebugUnitTest 通过。
```

---

## 6. 提示词 4 —— 鳍：鳍条、鳍膜、曲率、厚度

```
【任务】把纸片状的鳍改成有鳍条、有鳍膜、有曲率、有轻微张开的真实鳍。

修改文件：
  app/src/main/java/com/mosstudio/fishatlas/render/FishMesh.kt
  app/src/main/java/com/mosstudio/fishatlas/render/FishGlView.kt（只改片元着色器的 isFin 分支）

现状：addMedianFin / addFan / addFork / addFinlet / addPairedFin 生成的鳍
都是 1~2 个三角形构成的平面，法线被 lockNormal 锁死。侧看是一个刀片。

一、数据结构
Shape 新增字段（带默认值）：
  val dorsalRays: Int = 14
  val analRays: Int = 9
  val caudalRays: Int = 16
  val pectoralRays: Int = 14
  val pelvicRays: Int = 8
  val finThickness: Float = 0.0015f   // 相对 length

二、通用鳍条生成（写一个私有函数 buildFin，所有鳍复用）
参数：根部路径 root(s)（沿体表采样点，s ∈ [0,1]）、每条鳍条的方向与长度、鳍条数 rays。
对第 i 条鳍条（i = 0..rays-1）：
  s0 = i / (rays - 1)
  base = root(s0)                                   // 必须用 halfExtents 采样，保证贴体
  dir  = 鳍的展开方向，向下游（朝尾）倾斜 8~20°，向两侧张开
  len  = 长度 * (0.86 + 0.14 * sin(pi * s0))        // 中间长、两端短
  鳍条曲线用二次贝塞尔：控制点 = base + dir * 0.55 * len + 外法线 * 0.12 * len
  沿曲线采 5 段（span），得到脊线 points[k]，k = 0..4
  每条鳍条做成一条宽 finThickness*20 的薄条带（正反两面各一层，保证双面可见）
鳍条之间用鳍膜连接：相邻两条鳍条的脊线插值，膜面向内凹 0.06 * len（沿鳍面法线）。

三、鳍条信息的编码（重要，不许改顶点格式）
顶点只有 9 个 float，没有额外通道。鳍的横向位置用 part 的小数部分编码：
  part = 鳍类别 + (i + 0.5) / rays
    鳍类别：1 = 背鳍/臀鳍/尾鳍/脂鳍/腹鳍，2 = 胸鳍（沿用现有语义）
  uv.x 仍然 = 体轴 u（游动相位用，必须保持）
  uv.y = 沿鳍条方向的参数：0 在鳍基，1 在鳍缘
片元着色器里：
  float finKind = floor(vPart);
  float rayR    = fract(vPart);      // 0..1 的鳍内横向坐标
  float spanT   = vUv.y;             // 0..1 的鳍条长度坐标
用 rayR 画鳍条纹（浅色脊线 + 深色凹槽），用 spanT 让鳍缘半透明、鳍基更实。
这一步只允许改动片元着色器里 `if (isFin)` 那一块，其它分支不许碰。

四、各类鳍的形态要求
- 背鳍：根部沿 u ∈ [dorsalFrom, dorsalTo]，高度 sin 包络但引入 3 段起伏（硬棘 + 软条），
  硬棘部分的鳍条加粗 1.6 倍、末端更尖（鲤科无硬棘，用 profile 判断：Tuna/Deep 用软条）。
- 臀鳍：同背鳍，但高度整体小 35%，向前倾斜。
- 尾鳍：叉形（Forked/Lunate/Emarginate）按 tailLength 与 tailSpan 排布射线；
  上下叶各自呈扇形展开，且上下叶尖端向 ±Z 各张开 0.06 * tailSpan（现在完全共面，
  一转视角就是纸片）；中央凹口深度由现有 notch 参数控制。
  叉形尾的后缘要超出尾柄 2% 长度作平滑过渡。
- 胸鳍：根部 u ≈ 0.76，沿体侧下方，向斜后下方展开，迎角 22°，展向带 12° 扭转。
- 腹鳍：根部 u ≈ 0.5，位于腹面 z ≈ ±0.28 * halfW，几乎水平向后。
- 脂鳍（adipose）与离鳍（finlets）保持现有位置，但同样用 buildFin 生成（鳍条数 3 / 1）。
- 所有鳍的根部必须与体表重合（同一 halfExtents 采样），避免出现缝隙或穿插。

【验收】
1. 回复里给出每种鳍的鳍条数、根部起点 u、鳍缘外伸长度 / 体长。
2. 胸鳍根部的顶点与体表最近顶点距离 < 0.005 * length（无缝）。
3. 尾鳍上下叶尖端的 z 坐标绝对值 > 0.04 * tailSpan（说明真的张开了）。
4. 每个鳍的顶点数 > rays * 6（说明是条带不是三角形）。
5. 片元着色器只改了 isFin 分支，git diff 里其它分支零改动。
6. ./gradlew :app:testDebugUnitTest 通过（finIndices 不能为空）。
```

---

## 7. 提示词 5 —— 脊椎式游动形变

```
【任务】把顶点着色器里"整段平移"的假游动改成侧向波动传播 + 尾部滞后 + 胸鳍划水。

只修改 app/src/main/java/com/mosstudio/fishatlas/render/FishGlView.kt 的 VERTEX 着色器与对应 uniform。

现状：
  float env = 1.0 - smoothstep(0.02, 0.62, aUv.x);
  float wave = sin(aUv.x * 10.0 - uTime * 3.4) * env * uSwim;
  p.z += wave;
问题：振幅在 u=0.62 处被硬截断（出现折线）、波长固定 10 个正弦（体长倍数不对）、
      头部也跟着晃、波形不传播到尾鳍后缘。

改成：
  float u = aUv.x;                                     // 0 尾柄 -> 1 吻端
  // 1) 振幅包络：尾部最大，头部几乎为零，指数增长而不是 smoothstep 截断
  float amp = uSwimAmp * (0.02 + 0.98 * pow(1.0 - u, 1.8));
  // 2) 相位：波长约 1.4 个体长 => 2π/1.4 ≈ 4.5
  float phase = uTime * uSwimFreq - u * 4.5;
  float dz = amp * sin(phase);
  // 3) 局部走向对 u 的导数，用于防止弯曲处被"剪断"
  float dzd = -amp * 4.5 * cos(phase);
  float squash = inversesqrt(1.0 + dzd * dzd);
  p.z = aPos.z * squash + dz;
  // 4) 体长二阶补偿（很小，但能消掉"拉伸感"）
  p.x += 0.5 * dz * dzd * uBodyScale;                  // uBodyScale 新 uniform，取 1.72

新增 / 调整 uniform：
  uSwimAmp   默认 0.055 * 1.72 ≈ 0.095   // 最大侧向位移约为体长的 5.5%
  uSwimFreq  默认 1.6                    // 弧度/秒
  uBodyScale 默认 1.72

鳍的处理：
- 尾鳍（part 整数部分 1 且 u < 0.12）自然继承上面的 dz，但要让后缘比鳍基多滞后 0.15 个周期：
  dz_fin = dz(u = 0.0) * (1.0 + 0.18 * (vUv.y - 1.0))，即鳍缘摆幅再大 18%。
- 背鳍 / 臀鳍（part 1，其它位置）：绕根部做 ±2.5° 的摆动，用 vUv.y 做权重。
- 胸鳍（1.5 < part < 2.5）：不再用现在"整片上下平移"的做法，改成绕鳍基旋转：
    angle = sin(uTime * uFinFreq + vUv.y * 1.2) * 0.35   // 约 20°
  以鳍基为轴把顶点绕 X 轴旋转（鳍基坐标由 part 与 vUv.y=0 处的近似点在着色器里算出来：
  用 aPos - 该截面中心，截面中心取 (aPos.x, 0, 0) 在胸鳍处的 y/z 由 aPos 与 squash 推出）。
  如果该近似实现不稳定，退化为：沿鳍面法线做 0.05 * length 的往复张开，但必须在回复中说明选了退化方案。
- 口须（part 5）：相位再滞后 0.3，摆幅 0.4 倍。

镜头联动（已存在 calm）：
  uSwimAmp *= smoothstep(0.7, 2.0, distance) 的倒数形式：
  相机贴近（distance < 1.2，进入 Focus.Scales）时振幅降到 25%，避免细看时甩出画面。

【验收】
1. 回复里给出：u = 0 / 0.3 / 0.6 / 0.9 四处的 amp 实测值，需单调且 u=0.9 处 < 0.05 * u=0 处。
2. 尾鳍缘的最大侧向位移 ≈ 1.18 × 尾柄处的位移。
3. u = 0.62 附近 p.z 对 u 的一阶差分没有跳变（说明硬截断已去掉）。
4. 头部任何顶点的位移绝对值 < 0.02 * uSwimAmp（说明头基本不动）。
5. 胸鳍方案落地情况说明（旋转 or 退化）。
```

---

## 8. 提示词 6 —— 材质与光照（真实感的主要来源）

```
【任务】重写片元着色器，做出有水膜、有鳞、有透光鳍、有菲涅尔的鱼类材质。

只修改 app/src/main/java/com/mosstudio/fishatlas/render/FishGlView.kt 的 FRAGMENT 着色器与 uniform 绑定；
如需要额外的贴图坐标，允许用已有的 uv 和 part，不允许新增顶点通道。

一、光照模型（替换现在的"单方向光 + 常数环境光"）
- 主光 L1：方向 normalize(0.30, 0.82, 0.48)，色温偏暖 vec3(1.0, 0.96, 0.88)，强度 1.0
- 补光 L2：方向 normalize(-0.45, -0.30, 0.85)，冷色 vec3(0.42, 0.62, 0.78)，强度 0.35
- 半球环境光：法线朝上取水面色 vec3(0.16, 0.30, 0.34)，朝下取沙泥色 vec3(0.10, 0.09, 0.06)，
  用 mix(groundCol, skyCol, N.y * 0.5 + 0.5) 混合
- 环境反射：不要用常数。用一个解析的"水族箱"梯度：
  envRefl = mix(vec3(0.05,0.10,0.13), vec3(0.55,0.72,0.80), smoothstep(-0.6, 0.9, R.y))
  其中 R 是反射向量。这样鱼身上会有一条随视角移动的亮带，立刻不像塑料。

二、皮肤双高光
- 粗糙度 rough = mix(0.42, 0.14, uMetal)
- 高光用双叶：宽叶（指数 = 2 / rough^4 * 0.08）+ 窄叶（指数 = 2 / rough^4）
  乘上菲涅尔 F = 0.03 + 0.97 * pow(1 - NdotV, 5)
- 水膜层：额外乘一层 pow(1 - NdotV, 3) * 0.25 的高光，只在体表（part 0）生效

三、鳞片（所有鱼，不再只对 carp 开启）
Shape / FishSpecies 新增字段（带默认值）：
  val scaleStyle: Int = 1     // 0 光滑无鳞、1 圆鳞、2 栉鳞、3 硬鳞/骨板
  val scaleSize: Float = 0.035f  // 相对 length
- 用和现在 carp 分支类似的做法：在 uv 空间构造错位圆鳞格，求到最近鳞心的距离
- 圆的左右比按 1 : 1.15（鳞片沿体轴方向拉长）
- 鳞片覆盖方向朝尾：重叠边缘的法线朝向 u 减小的一侧，即鳞片前缘厚、后缘薄
- 鳞片法线扰动用现有的 dFdx/dFdy 切线基底重建（carp 分支已有，把它抽成函数复用）
- 鳞片区只在 u ∈ [0.10, 0.92]、且避开鳃盖后缘与腹面中央（腹面无鳞或鳞更小）
- 抗锯齿：aa = clamp(length(fwidth(q)) * 0.55, 0.0015, 0.02)，远离时自动淡出到纯色，
  避免摩尔纹。这一点必须保留。
- 每片鳞给一个 5% 的随机明度差（用 hash），否则网格感很强
- 侧线：沿 v ≈ 0.25 与 0.75 各一条（两侧体侧中线偏上），一条宽 1.5% 体高的沟：
  法线扰动 -0.35，颜色乘以 0.94，鳞片在这条带上断开 15% 的宽度。

四、背腹渐变（现有逻辑保留但加强）
bellyW / backW 的分界改成跟随体高比例而不是固定值 -0.16 ~ 0.18：
  float h = vUp / uHalfHeightAtUv;      // uHalfHeightAtUv 由新增 uniform 或近似常数给出
  float backW = smoothstep(0.05, 0.55, h);
  float bellyW = 1.0 - smoothstep(-0.55, -0.05, h);
背部颜色再乘 0.92（水中背部更暗），腹部乘 1.04 并加一点暖色（throat 偏黄）。

五、鳍（薄 + 透光）
- isFin 分支：spanT 越大越透（alpha 从 1.0 降到 0.55），启用混合：
  GLES30.glEnable(GLES30.GL_BLEND); glBlendFunc(SRC_ALPHA, ONE_MINUS_SRC_ALPHA)，
  只在绘制鳍的那一次 draw call 前后开关。
- 次表面透光：sss = pow(clamp(dot(-N, L1), 0.0, 1.0), 1.6) * 0.8 + 0.2 * pow(1.0 - abs(N.y), 2.0);
  颜色往暖红偏：base = mix(base, base * vec3(1.25, 0.85, 0.72), sss * 0.55)
- 鳍条：用 rayR（见提示词 4）画浅色脊线，宽度 12% 的鳍条间距；鳍缘再压一道 0.9 倍暗边

六、眼睛
- 巩膜：base = vec3(0.93, 0.90, 0.82)，高光 1.4 倍
- 虹膜：以瞳孔中心为原点做一个环带（用 uv 或 vPart=3 的位置半径判断），颜色取 uAccent 混一点铜色
- 角膜：在巩膜球外再叠一层菲涅尔（F * 0.35）的镜面反射，加一点点蓝
- 瞳孔：vec3(0.012)，高光 0.3 倍，但要有一个小的圆形镜面点（用现有的 spec 项）

七、图案 Pattern
把现在用 sin 叠加生成的所有纹路改成 hash 值噪声：
  float hash21(vec2) 已有；再写 valueNoise2D / fbm4 层
- Bands：沿 u 方向的条纹，带宽随机 0.6~1.4 倍，边缘用噪声扰动 ±6%
- Spots：泊松感的圆斑，半径随机 ±30%，避开腹部
- Koi：两团噪声阈值化的红白 + 边界柔和
- Clown：三条竖直白带，白带边缘带黑线，鳍也染白
- Mottled / Silver：fbm 低频斑驳 + 沿体高的明度梯度
所有图案都要乘上背腹渐变，禁止出现"水平条纹切断腹部"的情况。

八、色调映射
- 输出前做 ACES 近似：x / (x * (2.51x + 0.03) / (x * (2.43x + 0.59) + 0.14))
- 再做 gamma 1/2.2
- 现在没有这一步，颜色发灰发暗

【验收】
1. 回复中给出光照三部分的数值与混合方式。
2. 说明鳞片在 Focus.Scales 下（相机距离约 0.98）每片鳞约覆盖多少像素。
3. 说明鳍的混合开关位置（哪两个 glEnable/glDisable 之间），确认没有让身体也参与混合。
4. 说明抗锯齿与摩尔纹的处理（fwidth 阈值）。
5. 给出 19 种鱼里哪些设 scaleStyle=0（光滑），并说明理由（鳗、鲶、带鱼等）。
6. ./gradlew :app:testDebugUnitTest 通过。
```

---

## 9. 提示词 7 —— 背景、景深线索与相机

```
【任务】给鱼一个水下环境，并用雾、暗角、接触阴影把"模型浮在空中"的廉价感去掉。

只修改 app/src/main/java/com/mosstudio/fishatlas/render/FishGlView.kt。

一、背景（不要再用 glClearColor 单色）
用一个全屏三角形（或全屏 quad）在绘制鱼之前画背景：
- 垂直渐变：底部 vec3(0.012, 0.045, 0.055)，顶部 vec3(0.06, 0.16, 0.19)
- 按 fish.water 微调色相（现有 Water 分支保留语义，但改成 3 个颜色的表）
- 加低频焦散：两层 fbm 噪声，一层缓慢漂移，强度 0.05，只影响背景与雾色，不影响鱼
- 暗角：length(screenUv - 0.5) 的 4 次方，乘 0.18 的压暗
- 注意：背景着色器要有自己的 program，或者复用主 program 用一个 uIsBackground 分支；
  选后者的话必须在顶点着色器里跳过所有形变

二、水下雾（深度线索，性价比最高的一步）
在鱼的片元里加：
  float dist = length(uCamPos - vWorld);
  float fog = 1.0 - exp(-dist * 0.16);
  color = mix(color, uFogColor, fog * 0.55);
uFogColor 与背景顶部色一致。远端的鱼鳍自然融入背景，深度感立刻出来。

三、接触阴影
在 y = -0.62 平面画一个椭圆软阴影：
- 位置：鱼体投影中心，长轴 = 0.9 * 体长，短轴 = 0.22 * 体长
- 用 smoothstep 生成柔和边缘，叠加两次（内实外虚），颜色 = 背景色 * 0.72
- 可以画在背景之后、鱼之前，用混合
这样鱼是"在水里"而不是"在虚空里"。

四、相机
- fov 34° -> 30°（减少广角畸变，鱼体比例更真实）
- 默认姿态改：yaw = 78°（略斜侧 3/4 视角，比正侧面更有立体感），pitch = 0.16
- 构图：鱼的中心落在屏幕垂直 46% 处（现在居中偏下一点更自然）
- 按鱼种设置默认姿态（在 FishRenderer.show() 里按 species 覆盖）：
    flat == true（牙鲆）：pitch = 1.15, yaw = 0.0（俯视，否则只能看到一条细边）
    profile == Eel / Ribbon（鳗、带鱼）：distance = 3.6
    profile == Deep / Round（鲫、鳜、金鱼、小丑鱼）：distance = 2.9
- 空闲微动：主线程不要动，渲染循环里 yaw 在 goal 附近加 ±1.2° 的 0.11 Hz 正弦，
  pitch 加 ±0.6° 的 0.07 Hz——人眼对"完全静止"很敏感，微动会大幅提升"活物感"
- Focus 的四个预设保持现有语义，但 Head 的 lookX 改成由 headRatio 推出，
  不要写死 0.48（头长不同的鱼会瞄偏）

五、性能
- 必须在回复中报告：总顶点数、每帧 draw call 数、是否新增透明混合 pass
- 目标：中端 Android 设备 60fps；如果超过 12 万顶点请说明如何降级

【验收】
1. 回复中给出背景三个颜色的具体值与焦散实现方式。
2. 说明雾的距离系数，以及 Focus.Scales（距离 0.98）下雾的影响比例（应 < 3%）。
3. 说明接触阴影的绘制时机与混合模式。
4. 牙鲆、鳗、带鱼、金鱼四种鱼的默认相机参数（yaw/pitch/distance）具体数值。
```

---

## 10. 提示词 8 —— 逐物种校准（最后一步）

```
【任务】用下面这张表校准 19 种鱼的比例，替换现在明显失真的数值。

修改 app/src/main/java/com/mosstudio/fishatlas/data/FishCatalog.kt，
必要时先在 FishSpecies.kt 补上带默认值的新字段（depthRatio / widthRatio / headRatio）。

含义：
  depthRatio = 最大体深 / 体长        （就是 2 * maxHalfHeight / length）
  widthRatio = 最大半宽 / 最大半高     （侧扁度，越小越扁）
  headRatio  = 头长 / 体长

| id        | 中文     | depthRatio | widthRatio | headRatio | 备注 |
|-----------|----------|-----------:|-----------:|----------:|------|
| carp      | 鲤鱼     | 0.33 | 0.45 | 0.26 | 现在 0.44，太圆 |
| crucian   | 鲫鱼     | 0.42 | 0.40 | 0.25 | 现在 0.68，严重失真 |
| grass     | 草鱼     | 0.23 | 0.60 | 0.22 | 基本正确，微调 |
| silver    | 鲢鱼     | 0.28 | 0.55 | 0.28 | 现在 0.44 |
| bighead   | 鳙鱼     | 0.32 | 0.60 | 0.33 | 头大，headRatio 要大 |
| black     | 青鱼     | 0.26 | 0.60 | 0.24 | 现在 0.27，基本对 |
| bass      | 花鲈     | 0.28 | 0.45 | 0.28 | 现在 0.35 |
| mandarin  | 鳜鱼     | 0.32 | 0.42 | 0.30 | 现在 0.73，最离谱 |
| tilapia   | 罗非鱼   | 0.42 | 0.45 | 0.28 | 现在 0.66 |
| croaker   | 大黄鱼   | 0.28 | 0.42 | 0.27 | 现在 0.47 |
| hairtail  | 带鱼     | 0.08 | 0.25 | 0.18 | 现在 0.106，接近 |
| flounder  | 牙鲆     | 0.45* | 0.30* | 0.22 | *flat 分支：0.45 是平面轮廓，0.30 是厚度/轮廓；现在 0.74 太宽 |
| catfish   | 鲶鱼     | 0.17 | 0.75 | 0.22 | 现在 0.225 |
| eel       | 日本鳗鲡 | 0.055 | 0.65 | 0.15 | 现在 0.089 |
| salmon    | 大西洋鲑 | 0.24 | 0.55 | 0.24 | 现在 0.30 |
| tuna      | 黄鳍金枪鱼 | 0.27 | 0.75 | 0.26 | 现在 0.25，接近 |
| clown     | 眼斑双锯鱼 | 0.47 | 0.48 | 0.30 | 现在 0.84 |
| koi       | 锦鲤     | 0.30 | 0.45 | 0.26 | 现在 0.49 |
| goldfish  | 金鱼     | 0.52 | 0.50 | 0.32 | 现在 0.91 |

同时设置（这几项新字段如果还没有就一并加到 Shape）：
  scaleStyle：0（光滑）= eel, catfish, hairtail；1（圆鳞）= 其余淡水鱼与鲑；2（栉鳞）= bass, mandarin, tuna, croaker, clown；3（硬鳞）= 暂不使用
  mouthType：1（上位）= silver, bighead；2（下位）= carp, crucian, grass, black, catfish, flounder；
             0（端位）= 其余
  eyeScale：bighead 1.20，flounder 0.85（且双眼同侧），clown 1.10，其余 1.0

要求：
- 只改数值与新增字段，不要动 dorsalFrom/dorsalTo/analFrom 等位置参数；
  但如果 headRatio 比原来假设的 0.26 明显更大（> 0.30），把 dorsalFrom 相应后移
  headRatio - 0.26 的距离，避免背鳍长到头上。
- 保持 shape.height / shape.width 的旧字段仍然有效（depthRatio 为 0 时行为不变），
  这样万一新逻辑有问题也能退回。
- 不要动 colors / pattern / 文案，本次只校准几何比例。

【验收】
1. 回复里给出 19 种鱼校准后的 depthRatio 实测值（用 2*maxHalfHeight/length 算），
   与表中目标值误差 < 2%。
2. 列出所有被改动过 dorsalFrom 的鱼种及新旧值。
3. 列出 scaleStyle / mouthType 的最终分配表。
4. ./gradlew :app:testDebugUnitTest 通过。
```

---

## 11. 总验收清单

按顺序做完后，用这四个 Focus 逐一检查（[FishDetailScreen.kt](app/src/main/java/com/mosstudio/fishatlas/ui/FishDetailScreen.kt) 里已有按钮）：

| Focus | 距离 | 通过标准 |
|---|---|---|
| Whole | 3.15 | 侧面轮廓符合表 8 的比例；尾柄明显细于躯干；背脊收窄、腹部略平；鳍缘有起伏而不是一条直线 |
| Head | 1.15 | 口是一个洞（能看见暗色口腔）；鳃盖有明确后缘沟；眼球半嵌且左右对称；鼻孔是凹不是凸 |
| Scales | 0.98 | 鳞片无摩尔纹；鳞缘有覆瓦阴影；侧线是一条凹带且鳞片断开；高光随视角移动 |
| Tail | 1.35 | 叉口深度与表一致；上下叶在 Z 方向张开；尾鳍缘比鳍基摆幅大；没有纸片感 |

其它硬指标：
- 60fps（中端机），顶点数 < 12 万
- 19 种鱼全部能构建成功，无 NaN、无破面、无翻转法线
- `./gradlew :app:testDebugUnitTest` 全绿，且 `app/src/test` 未被修改
- git diff 只出现在 `render/`、`data/` 两个目录

---

## 12. 弱模型常见翻车与补救提示词

**症状 1：一次把 FishMesh.kt 全重写，编译不过**
> 撤销你上一条的全部改动，回到 git HEAD 状态（`git checkout -- <文件>`）。
> 只做一件最小的事：<具体一条>。其它一律不动。

**症状 2：把 Shape 的字段改名/顺序改了，19 条数据全红**
> `Shape` 和 `FishSpecies` 只能用「追加带默认值的新字段」的方式改。
> 把改名/改顺序的部分回退，改成在末尾追加 `val xxx: Float = 默认值`。

**症状 3：为了"更真实"引入了纹理图片或依赖**
> 本项目禁止任何外部资产与依赖，删掉你新增的 import / 依赖 / 资源文件。
> 所有细节必须由代码和着色器算出来。

**症状 4：为了让鱼好看把体深偷偷改小，和参数表对不上**
> 不许在校准之外的步骤里改 height/width。
> 现在给出每种鱼实测的 2*maxHalfHeight/length，并说明与目标值的偏差。

**症状 5：法线变反，鱼变成"内外翻转"**
> 检查 tri() 里的叉积顺序与顶点环绕方向。当前约定：正面朝外，叉积用 (b-a)×(c-a)。
> 给出一个具体面的三个顶点坐标与算出的法线，确认它朝外。

**症状 6：着色器编译报错（GLSL ES 3.0 语法）**
> 注意：GLSL ES 3.00 没有 `inverse()` 的标量版、`texture2DLod`、`varying` 关键字；
> 片元里必须声明 `precision highp float;`；不能对 `out` 变量做 +=。
> 逐行贴出报错的那一行和你的写法。

---

## 附录 A：如果走「AI 生成三维资产」路线（可选，不推荐）

这条路能出更真实的模型，但要引入 glTF 加载器与资产文件，和当前"纯程序化"的架构冲突，
而且弱模型很难把加载、骨骼、法线、材质这一整套接对。若仍要试：

生成提示词模板（英文，喂给 Tripo / Meshy / Hunyuan3D 这类工具）：

```
A single high-fidelity game-ready 3D model of {SPECIES_ZH} ({SCIENTIFIC}),
adult specimen, neutral swimming pose, mouth slightly open, fins spread naturally.
Orthographic side view reference. Physically accurate anatomy: correct body depth
ratio {DEPTH}% of fork length, laterally compressed body, distinct dorsal keel,
{SCALE_TYPE} scales, lateral line visible, gill cover with defined rear margin,
eyes with irises, {FIN_LAYOUT}.
Realistic PBR: wet glossy skin, subtle subsurface scattering in thin fins,
scale normal detail, no cartoon styling, no text, no base, no environment.
Single closed watertight mesh, UV unwrapped, 4K texture set (basecolor, roughness,
normal, opacity for fins), Y-up, forward = +Z, length normalized to 1 meter.
```

落地至少要改：新增 `assets/`、一个 glTF 解析器、把 `buildFishMesh` 换成模型加载、
把相机归一化到模型包围盒。工作量约等于重写 render 层，**不如把上面 8 条提示词先做完**。

## 附录 B：这套拆法的理由

真实感在观者的眼睛里由三件事决定，按贡献排序：

1. **轮廓**（60%）——体深比、背脊、腹部、鳍的展开角度。这就是 P1/P2/P8，几乎不写数学，只改数据。
2. **结构细节**（25%）——口是洞、鳃盖是盖、鳍条是一根根、眼是凹进去的。这就是 P3/P4。
3. **材质与光**（15%）——水膜高光、鳞片覆瓦、鳍透光、深度雾。这就是 P5/P6/P7。

所以顺序必须是先轮廓后材质。反过来做（先堆着色器）最容易出现"精细的丑"：
鳞片很清楚，但整条鱼是个气球。
