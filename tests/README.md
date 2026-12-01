# 接口与负载测试

Postman 导入 `api/classroom.postman_collection.json`，在私有环境中设置 teacherPassword、studentPassword。
集合创建带测试标识的课堂；可用 Newman 命令行执行并保存 JUnit 报告。不要把填入密码的环境文件提交 Git。
媒体上传、重复提交及任务完成由 Java 集成测试覆盖。

JMeter 打开 `performance/classroom.jmx`。环境变量 `JMETER_AUTHORIZATION` 为测试账号的完整 Basic 请求头。
运行前创建专门测试课堂，传入其编号；不要把负载反馈混入真实课堂。

```powershell
jmeter -n -t tests/performance/classroom.jmx -JclassroomId=3 -Jclients=60 -Jrounds=5 -l artifacts/load.jtl
```

每轮包含一次查询和一次反馈，共 600 请求。记录失败率和 P95，不只看请求是否返回。
`scripts/benchmark_teaching.py` 用于模拟学生同时提交反馈和读取课堂状态。各工具的负载方案不同，执行记录见 [验收证据](../docs/evidence/acceptance/README.md)，用例见 [测试方案](../docs/testing/acceptance-plan.md)。
