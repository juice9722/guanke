# 视觉服务结果契约

内部 `POST /v1/analyze` 返回版本 `1.0`。机器定义见 [vision-result.schema.json](vision-result.schema.json)，业务端由 `VisionResultValidator` 验证后保存到 `analysis_task.result_json`。

## 主流程

| 字段 | 类型与约束 | 含义 |
|---|---|---|
| `schema_version` | 字符串，固定 `1.0` | 契约版本 |
| `observations` | 数组，最多7200条，不可为null | 时间点上的临时观测；三分类流程记录检测到的人脸 |
| `time_seconds` | 有限数值，0–59 | 视频内采样时间 |
| `track_id` | 非负整数，最大7199 | 单次任务内的临时轨迹，不是学号或人数 |
| `bbox` | 四个有限非负坐标，左上与右下有序 | 原图坐标下的观测框 |
| `region` | `0-0`至`2-2` | 画面3×3区域 |
| `quality` | `VALID_FACE` / `FACE_UNAVAILABLE` | 人脸特征可用性 |
| `head_up` | boolean或null | 有校准依据时的抬头观测；不可用为null |
| `learning_state` | 对象或null | 旧窗口模型兼容字段；最终三分类流程固定为null |
| `features` | 18维有限数值数组或null | AU/头姿相关特征 |
| `summary.visible_observations` | 0–7200整数 | 观测次数 |
| `summary.valid_observations` | 0–7200整数 | 具有有效抬头判定的观测次数 |
| `summary.head_up_rate` | 0–1或null | 有效分母内的抬头比例 |
| `summary.coverage` | 0–1或null | 有效观测数/可见观测数 |

汇总必须与明细一致。无分母为null；检测到目标但全部不可用时覆盖率为0。未知值不能改写为“中性”或零分。字段类型、枚举、坐标顺序、数值边界、概率和汇总一致性均须检查，不能仅以HTTP200或存在字段判断成功。

契约无效时任务失败，进入媒体重试保留流程；不得保存为成功再删除源素材。任务成功后的原素材清理由媒体保留策略决定。上传、采样、候选数量、租约和内部调用期限受配置约束。

## 最终三分类

`AI_PIPELINE=posed-three-class`使用冻结的SCRFD定位、三帧B0骨干与三分类头。内部上传地址仍为`/v1/analyze`，输出增加`three_class_analysis`，与学生主动反馈、旧AU窗口字段分别保存。此模式不提供抬头判定；`head_up`、`learning_state`、`features`均为null，不能据此显示零抬头率。

| 字段 | 类型与约束 |
|---|---|
| `scope` / `purpose` | 固定`TEMPORARY_FACE_TRACKS` / `SCRIPTED_DEMONSTRATION` |
| `model_version` | 固定`posed-three-class-finetune-v2/fold-1/F` |
| `score_calibrated` / `student_identity` | 均为false |
| `minimum_native_face_pixels` / `minimum_valid_frames` | 固定48 / 2 |
| `sampled_frames` | 视频3帧，单图1帧；与顶层字段一致 |
| `tracks` | 最多360条，三次采样各最多120个候选形成的临时轨迹 |
| `tracks[].track_id` / `bbox` / `region` | 任务内临时编号、最后一次人脸框和3×3区域 |
| `tracks[].valid_frames` | 0–3；等于对应基础观测中`VALID_FACE`数量 |
| `tracks[].label` | `engaged`、`confused`、`bored`或`unknown` |
| `tracks[].scores` | 分类时为三个类别的有限0–1分值，和为1；unknown为null |
| `tracks[].unavailable_reason` | unknown为`INSUFFICIENT_VALID_FRAMES`，分类时为null |
| `summary` | `total_tracks`、`classified_tracks`、`unknown_tracks`、`coverage`及四类`counts` |

视频取15%、50%、85%位置的三个不同真实帧，限制60秒、3600帧、每帧2000万像素。分数最大项为输出类别；同一轨迹至少两个有效帧才分类，原生小脸、单图或不足时序保持unknown。轨迹数不等于人数。无轨迹时覆盖率为null；有轨迹时为已分类轨迹数/总轨迹数。检测到但不能分类的轨迹必须进入分母。

三个模型文件均核对冻结SHA-256；缺少任一模型时`/health`报告`three_class_ready=false`，上传返回503，不回退其他模型。模型摘要不符或输出非法时明确失败。部署覆盖配置为`compose.three-class.yml`，模型文件只读挂载，未纳入源码。模型输入与实验口径见[三分类模型契约](posed-shortclip-model.md)。

## 兼容字段

主服务保留可选的 `expression_analysis` 扩展解码能力，用于读取已有结果；它不是最终三分类模型。该字段标明 `DETECTED_FACE_OBSERVATIONS`、`EXPERIMENTAL`、`score_calibrated=false`、`student_identity=false`。其脸框明细、类别计数和覆盖率独立于人体观测，不能混用分母。

可分类行包含类别、完整分布及最大分值；不可用行不携带预测标签和分数。分值不是准确率。账号注销时由 `VisionArchive` 按白名单重建允许的匿名汇总，该扩展中的脸框和时序不保留。

`AI_PIPELINE=legacy` 用于兼容运行旧版 RTMO/LibreFace 配置。新版视频分析采用 `posed-three-class`。
