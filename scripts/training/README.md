# 三分类模型复现

本目录保存已采用的 v2 训练、验证选择与导出检查程序。分类为投入、困惑、无聊的摆拍表演标签；学生端主动反馈仍是独立数据来源。

程序读取 Git 外的冻结输入，不改变标签、人员分组、输入裁剪或训练参数。数据中包含 305 个先前批次人次片段和 320 个本批可用人次片段。每折按人员组整体切分，训练分区内部随机打乱。三段集体预留视频始终排除。

## 输入与环境

- `GUANKE_DEMO_DATA` 指向私有素材目录，默认 `private/classroom-data`。复现实验需要 `input-lock.json` 所列的人脸张量、分组清单、标签摘要和初始化权重。
- `GUANKE_TRAINING_OUTPUT` 指向新的输出目录；默认数据目录下的 `20261105/reshoot-training-v1/reproduction-v2`。程序拒绝覆盖原始结果，输出目录中同一阶段的日志也不覆盖。
- GPU 训练使用 PyTorch 2.6.0、CUDA、NumPy 1.26.4；评估使用 scikit-learn 1.6.1、joblib 和 threadpoolctl。安装环境与数据须事先准备，程序不修改全局设置或自动下载文件。
- `input-lock.json` 校验每个外部输入的 SHA-256；原始模型文件仅从本项目可信的冻结目录读取。

## 执行

在仓库根目录运行。`check` 只核对输入，后三步会明确执行对应计算，均使用 seed 42。

```powershell
python scripts/training/run.py check
python scripts/training/run.py train --python <已配置CUDA的Python路径>
python scripts/training/run.py evaluate
python scripts/training/run.py verify
```

训练最多 30 轮，验证 Macro-F1 连续 7 轮未改善即停止；只在第 4 轮起开放八个指定骨干参数，其他参数与 BatchNorm 统计保持冻结。F0 为冻结骨干对照。分类头为 LayerNorm(1280)、Dropout(0.35)、Linear(3)。AdamW 学习率分别为 0.0003 和 0.00001，权重衰减 0.001，批量为 8 个人次，梯度范数上限 1。增强仅作用于训练分区。

评估先用验证集从固定基线、F0、F 和 F-SVC 选择，保存选择文件后再计算该折测试指标；F-SVC 仅比较已冻结的均值或均值加标准差、C=0.1/1/10 六种组合。五折合并每个本批人次只计一次。训练限时 1800 秒，评估及 CPU 重载核对各限时 300 秒。

按拍摄组划分的五组验证准确率为 244/320（76.25%）。训练输出保存在单独目录，由部署配置选择推理权重。
