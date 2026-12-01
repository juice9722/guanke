# 系统结构与动态行为图

正式设计图直接维护在项目文档的 LaTeX/TikZ 源码中，与对应设计说明一起编译，不重复保存容易与行为失配的图源。

| 图 | 唯一来源 | 表达内容 |
|---|---|---|
| 系统上下文 | `docs/report/chapters/overview.tex` | Android、网页、业务服务、数据库及独立本地三分类演示的边界 |
| MVC分层 | `docs/report/chapters/design.tex` | 视图、控制器、安全、业务、领域、持久化与AI客户端依赖 |
| 领域类关联 | 同上 | Account、Group、Membership、Lesson、Event、AnalysisTask |
| 请求与回应时序 | 同上 | 认证、幂等、事务提交、教师回应及学生按游标获取提醒 |
| 课堂状态 | 同上 | READY、LIVE、PAUSED、ENDED、ARCHIVED及同班活动唯一规则 |
| 任务状态 | 同上 | PENDING、RUNNING、SUCCEEDED、FAILED和有界重试 |
| 数据库ER | `docs/report/chapters/data-api.tex` | 账号、班级、课次、事件、任务和课程关系 |
| 部署图 | `docs/report/chapters/operations.tex` | HTTPS代理、Java、MySQL、视觉服务与私有媒体 |

静态结构和动态行为位于设计章；静态评审和动态测试执行位于测试章。项目文档通过 `python scripts/build_docs.py` 构建。
