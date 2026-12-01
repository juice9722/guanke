"""Keep portable API check fixtures free of embedded credentials."""

import json
from pathlib import Path
from xml.etree.ElementTree import Element, SubElement, indent, ElementTree

ROOT = Path(__file__).resolve().parents[1]


def postman():
    def item(name, method, path, status, body=None, student=False, extra=None):
        request = {
            "method": method,
            "url": "{{baseUrl}}" + path,
            "auth": {
                "type": "basic",
                "basic": [
                    {
                        "key": "username",
                        "value": "student" if student else "teacher",
                        "type": "string",
                    },
                    {
                        "key": "password",
                        "value": "{{studentPassword}}"
                        if student
                        else "{{teacherPassword}}",
                        "type": "string",
                    },
                ],
            },
        }
        if body is not None:
            request["header"] = [{"key": "Content-Type", "value": "application/json"}]
            request["body"] = {
                "mode": "raw",
                "raw": json.dumps(body, ensure_ascii=False),
            }
        lines = [
            f"pm.test('HTTP {status}', () => pm.response.to.have.status({status}));"
        ]
        if extra:
            lines.append(extra)
        return {
            "name": name,
            "request": request,
            "event": [
                {"listen": "test", "script": {"type": "text/javascript", "exec": lines}}
            ],
        }

    collection = {
        "info": {
            "name": "课堂系统业务验收（会创建测试课堂）",
            "schema": "https://schema.getpostman.com/json/collection/v2.1.0/collection.json",
        },
        "variable": [
            {"key": "baseUrl", "value": "http://127.0.0.1:8080"},
            {"key": "teacherPassword", "value": ""},
            {"key": "studentPassword", "value": ""},
        ],
        "item": [
            item(
                "创建测试课堂",
                "POST",
                "/api/classrooms",
                200,
                {"name": "Postman 验收测试数据", "expectedStudents": 60},
                extra="pm.collectionVariables.set('classroomId', pm.response.json().id);",
            ),
            item(
                "学生反馈",
                "POST",
                "/api/classrooms/{{classroomId}}/feedback",
                200,
                {"emoji": "CONFUSED"},
                student=True,
            ),
            item(
                "拒绝学生读取他人反馈",
                "GET",
                "/api/classrooms/{{classroomId}}/feedback",
                403,
                student=True,
            ),
            item(
                "教师查询反馈", "GET", "/api/classrooms/{{classroomId}}/feedback", 200
            ),
            item(
                "非法反馈被拒绝",
                "POST",
                "/api/classrooms/{{classroomId}}/feedback",
                400,
                {"emoji": "INVALID"},
                student=True,
            ),
            item("CSV 导出", "GET", "/api/classrooms/{{classroomId}}/export", 200),
        ],
    }
    destination = ROOT / "tests/api"
    destination.mkdir(parents=True, exist_ok=True)
    (destination / "classroom.postman_collection.json").write_text(
        json.dumps(collection, ensure_ascii=False, indent=2), encoding="utf-8"
    )


def jmeter():
    root = Element("jmeterTestPlan", version="1.2", properties="5.0", jmeter="5.6.3")
    tree = SubElement(root, "hashTree")

    def prop(parent, name, value, kind="stringProp"):
        SubElement(parent, kind, name=name).text = value

    plan = SubElement(
        tree,
        "TestPlan",
        guiclass="TestPlanGui",
        testclass="TestPlan",
        testname="60 虚拟客户端反馈与查询",
        enabled="true",
    )
    prop(plan, "TestPlan.functional_mode", "false", "boolProp")
    args = SubElement(
        plan,
        "elementProp",
        name="TestPlan.user_defined_variables",
        elementType="Arguments",
    )
    SubElement(args, "collectionProp", name="Arguments.arguments")
    plan_tree = SubElement(tree, "hashTree")
    group = SubElement(
        plan_tree,
        "ThreadGroup",
        guiclass="ThreadGroupGui",
        testclass="ThreadGroup",
        testname="60 clients",
        enabled="true",
    )
    prop(group, "ThreadGroup.num_threads", "${__P(clients,60)}")
    prop(group, "ThreadGroup.ramp_time", "1")
    prop(group, "ThreadGroup.on_sample_error", "continue")
    loop = SubElement(
        group,
        "elementProp",
        name="ThreadGroup.main_controller",
        elementType="LoopController",
    )
    prop(loop, "LoopController.continue_forever", "false", "boolProp")
    prop(loop, "LoopController.loops", "${__P(rounds,5)}")
    group_tree = SubElement(plan_tree, "hashTree")
    headers = SubElement(
        group_tree,
        "HeaderManager",
        guiclass="HeaderPanel",
        testclass="HeaderManager",
        testname="Headers",
        enabled="true",
    )
    header_values = SubElement(headers, "collectionProp", name="HeaderManager.headers")
    for name, value in [
        ("Authorization", "${__groovy(System.getenv('JMETER_AUTHORIZATION'))}"),
        ("Content-Type", "application/json"),
    ]:
        header = SubElement(header_values, "elementProp", name="", elementType="Header")
        prop(header, "Header.name", name)
        prop(header, "Header.value", value)
    SubElement(group_tree, "hashTree")
    for name, method, path in [
        ("query", "GET", "/api/classrooms"),
        ("feedback", "POST", "/api/classrooms/${__P(classroomId,1)}/feedback"),
    ]:
        sampler = SubElement(
            group_tree,
            "HTTPSamplerProxy",
            guiclass="HttpTestSampleGui",
            testclass="HTTPSamplerProxy",
            testname=name,
            enabled="true",
        )
        for key, value in [
            ("domain", "${__P(host,127.0.0.1)}"),
            ("port", "${__P(port,8080)}"),
            ("protocol", "${__P(protocol,http)}"),
            ("path", path),
            ("method", method),
            ("connect_timeout", "10000"),
            ("response_timeout", "60000"),
        ]:
            prop(sampler, "HTTPSampler." + key, value)
        prop(sampler, "HTTPSampler.use_keepalive", "true", "boolProp")
        args = SubElement(
            sampler,
            "elementProp",
            name="HTTPsampler.Arguments",
            elementType="Arguments",
        )
        arguments = SubElement(args, "collectionProp", name="Arguments.arguments")
        if method == "POST":
            prop(sampler, "HTTPSampler.postBodyRaw", "true", "boolProp")
            argument = SubElement(
                arguments, "elementProp", name="", elementType="HTTPArgument"
            )
            prop(argument, "HTTPArgument.always_encode", "false", "boolProp")
            prop(argument, "Argument.value", '{"emoji":"ENGAGED"}')
            prop(argument, "Argument.metadata", "=")
        SubElement(group_tree, "hashTree")
    destination = ROOT / "tests/performance/classroom.jmx"
    destination.parent.mkdir(parents=True, exist_ok=True)
    indent(root)
    ElementTree(root).write(destination, encoding="utf-8", xml_declaration=True)


if __name__ == "__main__":
    postman()
    jmeter()
