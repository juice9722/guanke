# 测试设计与验收方法

本计划与项目文档正文第一章的质量要求配套。测试结果独立保存于`../evidence/acceptance/`；设计用例并不等于已执行通过。

## 用例设计

| 用例组 | 推导方法及输入 | 期望 | 实现测试 |
|---|---|---|---|
| 账号边界 | 等价类：合法/非法/已占用用户名；边界：新密码7、8、16、17位；旧登录密码独立兼容规则；错误邀请、禁用账号 | 注册拒绝不合法输入；角色不能靠客户端指定；错误登录不暴露账号是否存在 | AccountIntegrationTest、LoginThrottleTest、Android InputFeedbackTest |
| 注册码与教师账号状态 | 角色分别签发；过期、撤销、预检、注册后重复使用、同时核销、账号创建失败；教师停用和恢复 | 成功注册原子核销；停用撤销现有会话，恢复后可重新登录；保留教学记录 | AccountIntegrationTest；独立 MySQL 签发验证 |
| 登录生命周期 | 状态表：未登录→登录→保持登录→改密/重置/注销/主动退出；并发旧令牌请求 | 正确保留会话；改密、重置和注销撤销旧令牌；关闭App不改密码 | AccountIntegrationTest、AccountClosureIntegrationTest、Android SavedLoginDeviceTest |
| 角色与资源 | 决策表：学生/任课教师/其他教师/管理员 × 本班/他班 × 读/写 | 逐资源授权；他人课堂和结果不能被枚举；旧入口不交给错误教师 | TeachingIntegrationTest、ReviewRegressionIntegrationTest |
| 班级容量 | 边界：119→120可加入、120→121拒绝；重复加入；100班级/100课堂上限 | 容量受控，重复操作不重复写入 | TeachingIntegrationTest |
| 课堂状态 | READY/LIVE/ENDED状态表；同班两个READY并发开课；重复开始/结束 | 同班至多一个LIVE；事务和约束保持一致；非法转移拒绝 | TeachingIntegrationTest、ReviewRegressionIntegrationTest；真实MySQL矩阵 |
| 课堂请求 | 未回应→已回应/撤回；同一幂等键重复提交；并发回应；他人回应 | 单次提交，已回应只读，角色与归属正确 | TeachingIntegrationTest |
| 理解检查 | 同轮同一学生重复回复、原请求重试、同时回复；零回复、部分回复、全班回复；历史数据 | 一人一轮一次，重试返回原记录；各档占比以实际回复数为分母，已回复人数与班级总人数另列 | TeachingIntegrationTest、ClassroomRevisionTest |
| 课堂消息 | 安卓后台通知关闭、返回前台、有新请求或回应；网络中断、账号切换；教师工作台恢复可见 | 进入页面时检查消息；未显示的消息可以重试；读取进度按账号保存 | NotificationCursorTest、NotificationLifecycleTest、ClassroomRevisionTest |
| 组合统计 | 课程、班级、日期范围、事件类型；教师与管理员范围；返回页面 | 筛选与导出使用相同范围；历史汇总包含在次数中；恢复账号自己的筛选 | CombinedStatisticsIntegrationTest、test_combined_statistics.cjs |
| 上传与任务 | 空文件、错误格式、超100MiB、视频时长边界；AI拒绝/超时/200错误契约；任务租约到期 | 及时失败；不把无效契约当成功；失败文件保留重试窗口；有界重试 | ClassroomIntegrationTest、ReviewRegressionIntegrationTest、test_service_failures.py |
| 媒体保留 | 成功/失败 × 新策略/历史策略 × 24小时内/外；清理失败再试 | 新成功任务清理；失败24小时窗口；历史策略不被改写；清理可重入 | MediaRetentionIntegrationTest |
| 注销与汇总 | 有本人文本/媒体/反馈、其他成员记录、历史AI结果 | 清除本人资料和素材；保留他人记录与允许的匿名汇总 | AccountClosureIntegrationTest |
| AI边界 | 空画面、过小脸、模型缺失/损坏、NaN、标签非法、汇总不一致、重复取样 | 缺失是unknown或明确失败；不以0或中性补造；临时轨迹不等于人数 | test_pipeline.py、test_model_integrity.py、test_posed_finetune.py、后端VisionResultValidator相关测试 |
| 界面反馈 | 输入错误、账号密码错误、网络超时、复制、通知开启/关闭、空班级、切换班级 | 字段错误靠近字段；业务提醒可理解；不展示原始JSON/内部编码；导航一致 | Android界面测试、网页脚本测试及实际界面检查 |

测试文件的完整路径索引见`../traceability.csv`。代码覆盖率是补充度量，不能代替上述输入、状态、分支和异常条件的设计。

## 静态与动态检查

静态检查包括Java格式与缺陷扫描、Python Ruff、接口schema和源码结构审查；动态检查包括单元/集成测试、真实数据库事务、HTTP失败注入、浏览器/Android交互和负载。UML类图属于静态设计，时序/状态图属于动态设计，与测试分类不是同一概念。

## 性能、可靠性与兼容性

- 性能：固定数据库、硬件、网络、并发数、请求量与AI开关，记录成功率、P50/P95及资源峰值。当前隔离MySQL的60学生三轮共9,000次请求均成功，既有后端制品在Conda learn1客户端下复测P95为0.636、0.677、0.389秒，本机目标通过；此前未达标结果保留于remaining；该结果仅适用于所记环境，不能替代云端业务与AI并行负载。
- 可靠性：用终止工作器、任务租约失效、AI不可达、无效响应与清理失败验证恢复。恢复数据库后核对表计数、凭据指纹和媒体摘要；只启动成功不算恢复成功。
- 可用性：持续运行时长与故障次数不足时，不计算或承诺99.9%等长期可用率、MTBF或MTTR。
- 兼容性：分别记录H2与MySQL、Android模拟器与真机、桌面与手机浏览器。某一种环境通过不代表全部厂商系统已验收。
- 安全：验证认证、资源归属、CSRF、SQL参数化、XSS输出、CSV注入、上传边界、登录限流和会话撤销。密码重置必须经过管理员核实与授权，邮件不是身份验证凭证。

## 模型实验

采用最终三分类v2的固定分组、标签与预处理。训练内部打乱，不能先打散同一人的帧再分训练和测试。五组开发验证报告所有320个可用人次的分母、宏F1和各类召回；不可用样本另列。N089选作现场演示，集体视频只做覆盖观察；均不能被包装成新的独立总体准确率。完整复现需要授权的私有数据和冻结模型，公开源码提供推理及训练逻辑。
