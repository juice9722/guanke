# 源码和交付件复核

本次核对以观课 0.4.39 交付源码为基准。

| 检查 | 结果 |
| --- | --- |
| 在 `backend/` 执行 `mvnw.cmd -B -ntp -o verify`（JDK 21） | 212 项通过，Checkstyle、SpotBugs 和覆盖率门禁通过 |
| `node --test scripts/test_*.cjs` | 56 项通过 |
| 在 `ai/` 执行 `ruff check --no-cache .` 和 `python -m pytest -p no:cacheprovider`（Python 3.12） | Ruff 检查通过，128 项通过 |
| `python -m unittest discover -s tests -p 'test_*.py'` | 8 项通过，覆盖源文件筛选和压缩包布局 |
| 在 `android/` 执行 `gradlew.bat --offline testDebugUnitTest testReleaseUnitTest lintDebug assembleDebug assembleDebugAndroidTest` | Debug 和 Release 各 62 项单元测试通过，Lint 和构建通过 |
| 项目文档源码 | 项目文档重新生成成功，核对了生成文件中的 Android 版本号 |
