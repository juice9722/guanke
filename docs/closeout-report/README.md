# 观课结题报告

本报告兼作课程要求的实验报告，说明最终产品成果、非功能质量、系统设计、三分类方法与实测结果、部署使用和个人贡献。详细需求、UML、接口、数据字典与操作说明由 `docs/report` 中的《观课项目文档》统一提供，验收记录位于 `docs/evidence/acceptance`。

`report.md` 是正文源稿，`build_report.py` 生成 A4 Word 文档。

输出位置：

- `artifacts/final-product-cleanup/closeout/观课结题报告.docx`
- `artifacts/final-product-cleanup/closeout/观课结题报告.pdf`

从仓库根目录执行以下命令。需要 Python 3、Windows、桌面版 Microsoft Word，以及可用的宋体、黑体和微软雅黑字体；Python 依赖在 `docs/requirements.txt` 中固定版本。开发环境使用Conda learn1：

```powershell
conda activate learn1
python -m pip install -r docs/requirements.txt
python docs/closeout-report/build_report.py
python docs/closeout-report/render_report.py artifacts/final-product-cleanup/closeout/观课结题报告.docx artifacts/closeout-render
```

构建命令更新 Word 文件。渲染命令调用同目录 `export_word.ps1`，使用隐藏运行的 Microsoft Word 导出 PDF，再用 PyMuPDF 按 150 DPI 生成 `page-1.png` 等逐页图像及 `render.json`。渲染目录必须是新目录或空目录，避免混入其他版本的页面。

逐页检查图像后，可将渲染目录中的 PDF 复制到正式输出位置。渲染不修改源 Word 文件；检查图像和 `render.json` 不进入报告正文。若只需要导出 PDF，可直接运行：

```powershell
powershell.exe -NoProfile -File docs/closeout-report/export_word.ps1 -InputDocx "$PWD/artifacts/final-product-cleanup/closeout/观课结题报告.docx" -OutputPdf "$PWD/artifacts/final-product-cleanup/closeout/观课结题报告.pdf"
```
