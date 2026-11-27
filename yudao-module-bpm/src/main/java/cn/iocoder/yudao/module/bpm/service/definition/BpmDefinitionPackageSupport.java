package cn.iocoder.yudao.module.bpm.service.definition;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.w3c.dom.*;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.*;

/** 只重写明确的表单版本引用，不替换人员编号、款式编号、字段名或节点 ID。 */
public final class BpmDefinitionPackageSupport {
    private static final Set<String> VERSION_KEYS = Set.of(
            "sourceFormVersionId", "targetFormVersionId", "formVersionId", "formKey");
    private BpmDefinitionPackageSupport() {}

    public static void require(boolean valid, String message) {
        if (!valid) throw new ServiceException(400, "流程配置包：" + message);
    }

    public static JsonNode parseJson(String json) {
        try {
            JsonNode node = JsonUtils.getObjectMapper().readTree(json);
            require(node != null && !node.isMissingNode(), "JSON 配置不能为空");
            return node;
        } catch (ServiceException ex) { throw ex; }
        catch (Exception ex) { throw new ServiceException(400, "流程配置包：JSON 配置格式不正确"); }
    }

    public static Set<Long> references(String json) {
        Set<Long> ids = new LinkedHashSet<>();
        walk(parseJson(json), null, ids, 0);
        return ids;
    }

    public static String rewriteJson(String json, Map<Long, Long> mapping) {
        JsonNode root = parseJson(json);
        walk(root, mapping, new LinkedHashSet<>(), 0);
        return root.toString();
    }

    private static void walk(JsonNode node, Map<Long, Long> mapping, Set<Long> ids, int depth) {
        require(depth <= 64, "配置嵌套过深");
        if (node == null) return;
        if (node.isObject()) {
            ObjectNode object = (ObjectNode) node;
            List<String> keys = new ArrayList<>();
            object.fieldNames().forEachRemaining(keys::add);
            for (String key : keys) {
                JsonNode value = object.get(key);
                if (VERSION_KEYS.contains(key) && value.asText().matches("[1-9][0-9]*")) {
                    long id = positiveId(value.asText());
                    ids.add(id);
                    if (mapping != null) {
                        require(mapping.containsKey(id), "缺少表单版本 " + id + " 的快照");
                        if (value.isTextual()) object.put(key, mapping.get(id).toString());
                        else object.put(key, mapping.get(id));
                    }
                } else if (value.isTextual()) {
                    JsonNode nested = nestedJson(value.asText());
                    if (nested != null) {
                        walk(nested, mapping, ids, depth + 1);
                        if (mapping != null) object.put(key, nested.toString());
                    }
                } else walk(value, mapping, ids, depth + 1);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                JsonNode value = node.get(i);
                JsonNode nested = value.isTextual() ? nestedJson(value.asText()) : null;
                if (nested != null) {
                    walk(nested, mapping, ids, depth + 1);
                    if (mapping != null) ((com.fasterxml.jackson.databind.node.ArrayNode) node).set(i,
                            com.fasterxml.jackson.databind.node.TextNode.valueOf(nested.toString()));
                } else walk(value, mapping, ids, depth + 1);
            }
        }
    }

    private static JsonNode nestedJson(String text) {
        String value = text.trim();
        if (!(value.startsWith("{") || value.startsWith("["))) return null;
        // 一些表达式也是花括号开头，只解析合法 JSON，绝不执行脚本。
        try { return JsonUtils.getObjectMapper().readTree(value); }
        catch (Exception ignored) { return null; }
    }

    public static Set<Long> xmlReferences(String xml) {
        Set<Long> ids = new LinkedHashSet<>();
        visitXml(parseXml(xml), null, ids);
        return ids;
    }

    public static String rewriteXml(String xml, Map<Long, Long> mapping, String key, String name) {
        Document document = parseXml(xml);
        visitXml(document, mapping, new LinkedHashSet<>());
        NodeList processes = document.getElementsByTagNameNS("http://www.omg.org/spec/BPMN/20100524/MODEL", "process");
        require(processes.getLength() == 1, "完整配置包需包含一个 BPMN 主流程");
        Element process = (Element) processes.item(0);
        String oldKey = process.getAttribute("id");
        process.setAttribute("id", key);
        process.setAttribute("name", name);
        NodeList elements = document.getElementsByTagName("*");
        for (int i = 0; i < elements.getLength(); i++) {
            Element element = (Element) elements.item(i);
            for (String ref : List.of("bpmnElement", "processRef")) {
                if (oldKey.equals(element.getAttribute(ref))) element.setAttribute(ref, key);
            }
        }
        try {
            TransformerFactory factory = TransformerFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            StringWriter writer = new StringWriter();
            factory.newTransformer().transform(new DOMSource(document), new StreamResult(writer));
            return writer.toString();
        } catch (Exception ex) { throw new ServiceException(400, "流程配置包：BPMN 重写失败"); }
    }

    private static Document parseXml(String xml) {
        require(xml != null && !xml.isBlank(), "BPMN 内容为空");
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setAttribute("http://www.oracle.com/xml/jaxp/properties/maxElementDepth", "128");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            var builder = factory.newDocumentBuilder();
            builder.setErrorHandler(new DefaultHandler() {
                @Override public void fatalError(org.xml.sax.SAXParseException e) throws SAXException { throw e; }
            });
            Document document = builder.parse(new InputSource(new StringReader(xml)));
            require("definitions".equals(document.getDocumentElement().getLocalName()), "不是 BPMN 定义文件");
            return document;
        } catch (ServiceException ex) { throw ex; }
        catch (Exception ex) { throw new ServiceException(400, "流程配置包：BPMN 格式不正确或包含不安全的外部实体"); }
    }

    private static void visitXml(Node node, Map<Long, Long> mapping, Set<Long> ids) {
        if (node.getNodeType() == Node.ELEMENT_NODE) {
            NamedNodeMap attrs = node.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                if (VERSION_KEYS.contains(attr.getLocalName()) && attr.getNodeValue().matches("[1-9][0-9]*")) {
                    long id = positiveId(attr.getNodeValue());
                    ids.add(id);
                    if (mapping != null) {
                        require(mapping.containsKey(id), "缺少节点表单版本 " + id + " 的快照");
                        attr.setNodeValue(mapping.get(id).toString());
                    }
                } else {
                    JsonNode json = nestedJson(attr.getNodeValue());
                    if (json != null) {
                        walk(json, mapping, ids, 0);
                        if (mapping != null) attr.setNodeValue(json.toString());
                    }
                }
            }
        }
        if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
            JsonNode json = nestedJson(node.getNodeValue());
            if (json != null) {
                walk(json, mapping, ids, 0);
                if (mapping != null) node.setNodeValue(json.toString());
            }
        }
        for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) visitXml(child, mapping, ids);
    }

    private static long positiveId(String id) {
        try { return Long.parseLong(id); }
        catch (NumberFormatException ex) { throw new ServiceException(400, "流程配置包：表单版本编号超出范围"); }
    }
}
