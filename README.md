# 观课

观课帮助教师在上课时了解学生哪里没跟上。学生用 Android 应用表达感受、请求讲解或回复随堂检查，教师在 Android 或网页上跟进并查看报告。网页也提供短视频分析、账号管理和全局统计。

[网页入口](https://guanke.juiceworks.xyz/login) · [下载 Android 版](https://guanke.juiceworks.xyz/downloads/guanke.apk) · [管理员入口](https://guanke.juiceworks.xyz/admin/login)

| 目录 | 内容 |
| --- | --- |
| `backend/` | Spring Boot 后端、网页和 MySQL 迁移 |
| `android/` | Android 客户端 |
| `ai/` | Python 视频分析服务 |
| `docs/` | [接口](docs/api/backend-openapi.json)、[测试方案](docs/testing/acceptance-plan.md)、[部署说明](docs/report/chapters/operations.tex) |

## 本地运行

复制 `.env.example` 为 `.env`，填写配置，准备 SCRFD 检测器和三分类权重。在仓库根目录启动服务。各模型的路径见[模型清单](docs/model-registry.json)。

```sh
docker compose -f compose.yml -f compose.three-class.yml up -d --build
```

服务启动后打开[本地网页](http://localhost:8080/login)。用 Android Studio 打开 `android/`，使用 JDK 21 和 Android SDK 35 构建客户端。各模块的测试命令见[验证记录](docs/evidence/acceptance/delivery/source-verification.md)。
