"""Build the independent course closeout report from recorded engineering evidence."""

import hashlib
import json
from pathlib import Path

from docx import Document
from docx.enum.section import WD_SECTION_START
from docx.enum.table import WD_ALIGN_VERTICAL, WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Cm, Pt, RGBColor
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / "artifacts/final-product-cleanup/closeout"
OUT = WORK


def font(run, size=None, bold=None, east="宋体"):
    run.font.name = "Times New Roman"
    run._element.get_or_add_rPr().get_or_add_rFonts().set(qn("w:eastAsia"), east)
    run.font.color.rgb = RGBColor(0, 0, 0)
    if size is not None:
        run.font.size = Pt(size)
    if bold is not None:
        run.font.bold = bold


def style_font(style, size, east="宋体", bold=False):
    style.font.name = "Times New Roman"
    style.font.size = Pt(size)
    style.font.bold = bold
    style.font.italic = False
    style.font.color.rgb = RGBColor(0, 0, 0)
    rpr = style.element.get_or_add_rPr()
    rpr.get_or_add_rFonts().set(qn("w:eastAsia"), east)
    for theme in ["asciiTheme", "hAnsiTheme", "eastAsiaTheme", "cstheme"]:
        rpr.rFonts.attrib.pop(qn("w:" + theme), None)


def architecture(path):
    image = Image.new("RGB", (1600, 840), "white")
    draw = ImageDraw.Draw(image)
    regular = ImageFont.truetype("C:/Windows/Fonts/msyh.ttc", 29)
    small = ImageFont.truetype("C:/Windows/Fonts/msyh.ttc", 24)
    def box(rect, title, detail):
        draw.rounded_rectangle(rect, radius=12, fill="#f1f3f5", outline="#525b63", width=2)
        x1, y1, x2, y2 = rect
        draw.text(((x1+x2)/2, y1+27), title, font=regular, fill="black", anchor="mm")
        for index, line in enumerate(detail):
            draw.text(((x1+x2)/2, y1+69+index*33), line, font=small, fill="black", anchor="mm")
    def arrow(start, end, label=""):
        draw.line([start, end], fill="#30363b", width=3)
        x,y=end; sx,sy=start
        if abs(x-sx) > abs(y-sy):
            sign = 1 if x > sx else -1
            draw.polygon([(x,y),(x-sign*13,y-7),(x-sign*13,y+7)],fill="#30363b")
        else:
            sign=1 if y>sy else -1
            draw.polygon([(x,y),(x-7,y-sign*13),(x+7,y-sign*13)],fill="#30363b")
        if label: draw.text(((sx+x)/2,(sy+y)/2-18),label,font=small,fill="black",anchor="mm")
    box((50,45,520,180), "Android 客户端 Java", ["学生与教师交互 个人历史"])
    box((1080,45,1550,180), "Web 管理端", ["教师报告 管理员 统计与导出"])
    box((465,265,1135,420), "Java 后端 Spring Boot MVC", ["Controller → Service → DAO", "权限 课堂规则 异步任务 结果持久化"])
    arrow((285,180),(640,265),"HTTPS")
    arrow((1315,180),(960,265),"HTTPS")
    box((75,520,685,665), "Python 三分类服务", ["人脸检测  特征提取  短片分类"])
    box((915,520,1525,665), "MySQL 与媒体存储", ["账号  课次  反馈  任务与汇总"])
    arrow((640,420),(380,520),"受控 HTTP")
    arrow((960,420),(1220,520),"DAO")
    box((170,710,1430,825), "模型权重", ["人脸检测器  视觉特征骨干  分类头"])
    arrow((380,710),(380,665))
    image.save(path)


def make_document():
    OUT.mkdir(parents=True, exist_ok=True)
    diagram = WORK / "architecture.png"
    architecture(diagram)
    doc = Document()
    doc.core_properties.title = "观课项目结题报告"
    doc.core_properties.subject = "软件工程实践实验报告"
    doc.core_properties.author = "观课项目"
    doc.core_properties.keywords = "课堂反馈 软件工程实践 结题报告 非功能性需求 AI实验"
    normal = doc.styles["Normal"]
    style_font(normal, 12)
    normal.paragraph_format.line_spacing = 1.22
    normal.paragraph_format.space_after = Pt(4)
    normal.paragraph_format.first_line_indent = Pt(24)
    normal.paragraph_format.widow_control = True
    for name, size in [("Title",22),("Subtitle",15),("Heading 1",16),("Heading 2",13)]:
        style_font(doc.styles[name],size,"黑体",name != "Subtitle")
        pf=doc.styles[name].paragraph_format
        pf.first_line_indent=Pt(0);pf.space_before=Pt(8);pf.space_after=Pt(6)
        if name.startswith("Heading"):pf.keep_with_next=True
    # The bundled Word template contains blue paragraph rules in title styles.
    for border in list(doc.styles.element.iter(qn("w:pBdr"))):
        border.getparent().remove(border)
    style_font(doc.styles["Caption"],10.5)
    for section in doc.sections:
        section.page_width=Cm(21);section.page_height=Cm(29.7)
        section.top_margin=Cm(2.0);section.bottom_margin=Cm(1.9)
        section.left_margin=Cm(2.2);section.right_margin=Cm(2.2)
        section.header_distance=Cm(.9);section.footer_distance=Cm(.8)

    def p(text="", bold=False, size=None, indent=True, after=None):
        paragraph=doc.add_paragraph()
        paragraph.alignment=WD_ALIGN_PARAGRAPH.JUSTIFY
        if not indent:paragraph.paragraph_format.first_line_indent=Pt(0)
        if after is not None:paragraph.paragraph_format.space_after=Pt(after)
        font(paragraph.add_run(text),size,bold)
        return paragraph
    def h(text, level=1):return doc.add_paragraph(text,f"Heading {level}")
    def page(title):
        heading=h(title)
        heading.paragraph_format.page_break_before=True
    def bullet(text):
        paragraph=p("•  "+text,indent=False)
        paragraph.paragraph_format.left_indent=Pt(12)
        paragraph.paragraph_format.first_line_indent=Pt(-12)
    def table(headers, rows, widths):
        table=doc.add_table(rows=1,cols=len(headers));table.alignment=WD_TABLE_ALIGNMENT.CENTER
        table.autofit=False
        for column,width in zip(table.columns,widths,strict=True):column.width=Cm(width)
        tblpr=table._tbl.tblPr
        borders=OxmlElement("w:tblBorders")
        for name in ["top","left","bottom","right","insideH","insideV"]:
            element=OxmlElement("w:"+name);element.set(qn("w:val"),"single")
            element.set(qn("w:sz"),"4");element.set(qn("w:color"),"D9D9D9");borders.append(element)
        tblpr.append(borders)
        for index,values in enumerate([headers]+rows):
            cells=table.rows[0].cells if index==0 else table.add_row().cells
            trpr=cells[0]._tc.getparent().get_or_add_trPr()
            trpr.append(OxmlElement("w:cantSplit"))
            if index==0:trpr.append(OxmlElement("w:tblHeader"))
            for column,(cell,text) in enumerate(zip(cells,values,strict=True)):
                cell.width=Cm(widths[column]);cell.vertical_alignment=WD_ALIGN_VERTICAL.CENTER
                tcpr=cell._tc.get_or_add_tcPr();margins=OxmlElement("w:tcMar")
                for side in ["top","left","bottom","right"]:
                    margin=OxmlElement("w:"+side);margin.set(qn("w:w"),"75");margin.set(qn("w:type"),"dxa");margins.append(margin)
                tcpr.append(margins)
                if index==0:
                    shading=OxmlElement("w:shd");shading.set(qn("w:fill"),"E8EDF2");tcpr.append(shading)
                para=cell.paragraphs[0];para.paragraph_format.first_line_indent=Pt(0)
                para.paragraph_format.space_before=Pt(1);para.paragraph_format.space_after=Pt(2)
                para.paragraph_format.line_spacing=1.15
                para.alignment=WD_ALIGN_PARAGRAPH.CENTER if index==0 or column==0 else WD_ALIGN_PARAGRAPH.LEFT
                font(para.add_run(str(text)),10.5,index==0)
        gap=doc.add_paragraph();gap.paragraph_format.space_after=Pt(0);gap.paragraph_format.line_spacing=Pt(2);font(gap.add_run(""),2)
        return table

    doc.add_paragraph().paragraph_format.space_after=Pt(62)
    title=doc.add_paragraph("观课课堂反馈与视觉分析系统\n结题报告","Title")
    title.alignment=WD_ALIGN_PARAGRAPH.CENTER
    sub=doc.add_paragraph("软件工程实践实验报告","Subtitle");sub.alignment=WD_ALIGN_PARAGRAPH.CENTER
    p("对应课题 表情符号课堂情绪检查器系统",indent=False).alignment=WD_ALIGN_PARAGRAPH.CENTER
    doc.add_paragraph().paragraph_format.space_after=Pt(30)
    for text in ["软件工程实践"]:
        para=p(text,indent=False,after=14);para.alignment=WD_ALIGN_PARAGRAPH.CENTER

    section=doc.add_section(WD_SECTION_START.NEW_PAGE)
    section.header.is_linked_to_previous=False;section.footer.is_linked_to_previous=False
    pgnum=OxmlElement("w:pgNumType");pgnum.set(qn("w:start"),"1");section._sectPr.append(pgnum)
    hp=section.header.paragraphs[0];hp.alignment=WD_ALIGN_PARAGRAPH.CENTER
    font(hp.add_run("软件工程实践  观课项目结题报告"),9)
    hp.paragraph_format.first_line_indent=Pt(0)
    fp=section.footer.paragraphs[0];fp.alignment=WD_ALIGN_PARAGRAPH.CENTER;fp.paragraph_format.first_line_indent=Pt(0)
    font(fp.add_run("第 "),9)
    fld=OxmlElement("w:fldSimple");fld.set(qn("w:instr"),"PAGE");fp._p.append(fld)
    font(fp.add_run(" 页"),9)
    lines = Path(__file__).with_name("report.md").read_text(encoding="utf-8").splitlines()
    cursor = 0
    first = True
    while cursor < len(lines):
        line = lines[cursor].strip()
        if not line:
            cursor += 1
            continue
        if line.startswith("# "):
            if first:
                h(line[2:]); first=False
            else:
                if line.startswith(("# 4 ", "# 5 ")):
                    h(line[2:])
                else:
                    page(line[2:])
        elif line.startswith("## "):
            h(line[3:],2)
        elif line == "[ARCHITECTURE]":
            doc.add_picture(str(diagram), width=Cm(16.4))
            cp=doc.add_paragraph("图1 系统组件与数据流", "Caption")
            cp.alignment=WD_ALIGN_PARAGRAPH.CENTER
            cp.paragraph_format.first_line_indent=Pt(0)
        elif line.startswith("| "):
            rows=[]
            while cursor < len(lines) and lines[cursor].strip().startswith("| "):
                rows.append([c.strip() for c in lines[cursor].strip().strip("|").split("|")])
                cursor += 1
            table(rows[0], rows[1:], {2:[3.2,13.4],3:[3.2,6.8,6.6],4:[3.0,4.6,5.0,4.0],5:[3.4,3.3,3.3,3.3,3.3],6:[3.6,2.6,2.6,2.6,2.6,2.6]}[len(rows[0])])
            continue
        else:
            para=p(line)
            if "https://" in line:
                para.alignment=WD_ALIGN_PARAGRAPH.LEFT
        cursor += 1
    output=OUT / "观课结题报告.docx"
    doc.save(output)
    manifest={"output":str(output),"sha256":hashlib.sha256(output.read_bytes()).hexdigest(),"visual_review":"pending"}
    (OUT / "build.json").write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding="utf-8")
    print(output)

if __name__ == "__main__":
    make_document()
