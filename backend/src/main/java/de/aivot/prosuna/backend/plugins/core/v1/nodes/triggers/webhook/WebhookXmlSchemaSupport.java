package de.aivot.prosuna.backend.plugins.core.v1.nodes.triggers.webhook;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.w3c.dom.Element;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParserFactory;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates XML webhook bodies against the XSD of a webhook trigger and derives the process data keys it describes.
 */
final class WebhookXmlSchemaSupport {
    private static final String XSD_NAMESPACE = XMLConstants.W3C_XML_SCHEMA_NS_URI;
    private static final String DISALLOW_DOCTYPE_FEATURE = "http://apache.org/xml/features/disallow-doctype-decl";
    // The text of an element with attributes, as configured for the XML message converter in ServerConfiguration.
    private static final String TEXT_KEY = "$text";
    private static final int MAX_DEPTH = 16;

    private WebhookXmlSchemaSupport() {
    }

    /**
     * Compiles the schema. It must be self-contained: imports, includes and DTDs are not loaded from elsewhere.
     */
    @Nonnull
    static Schema compile(@Nonnull String xsd) throws SAXException {
        var factory = SchemaFactory.newInstance(XSD_NAMESPACE);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newSchema(new StreamSource(new StringReader(xsd)));
    }

    /**
     * @return the violations of the document, empty if it matches the schema
     * @throws SAXParseException if the document is not well-formed or declares a DTD
     */
    @Nonnull
    static List<String> validate(@Nonnull Schema schema, @Nonnull InputSource xml) throws SAXException, IOException {
        var validator = schema.newValidator();
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        validator.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

        var errors = new ArrayList<String>();
        validator.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException exception) {
            }

            @Override
            public void error(SAXParseException exception) {
                errors.add(format(exception));
            }

            @Override
            public void fatalError(SAXParseException exception) throws SAXException {
                throw exception;
            }
        });
        validator.validate(new SAXSource(createReader(), xml));
        return errors;
    }

    @Nonnull
    static String format(@Nonnull SAXParseException exception) {
        return "Zeile %d, Spalte %d: %s".formatted(exception.getLineNumber(), exception.getColumnNumber(), exception.getMessage());
    }

    /**
     * Derives the keys that the XML message converter produces for documents of this schema: the root element is
     * dropped, child elements and attributes become keys, repeated elements become lists ({@code [*]}) and the text of
     * an element with attributes becomes {@code $text}. Top-level elements referenced by other elements are not
     * treated as roots.
     */
    @Nonnull
    static List<WebhookProcessDataKey> deriveProcessDataKeys(@Nonnull String xsd) throws SAXException, IOException, ParserConfigurationException {
        var schema = parseSchema(xsd).getDocumentElement();
        var definitions = new Definitions(schema);

        var referencedElements = new HashSet<String>();
        var references = schema.getElementsByTagNameNS(XSD_NAMESPACE, "element");
        for (var i = 0; i < references.getLength(); i++) {
            var ref = ((Element) references.item(i)).getAttribute("ref");
            if (!ref.isEmpty()) {
                referencedElements.add(localName(ref));
            }
        }

        var roots = definitions.elements.values().stream()
                .filter(element -> !referencedElements.contains(element.getAttribute("name")))
                .toList();

        var keys = new LinkedHashMap<String, WebhookProcessDataKey>();
        for (var root : roots.isEmpty() ? definitions.elements.values() : roots) {
            collectElementContent(definitions, root, "", keys, 0);
        }
        return List.copyOf(keys.values());
    }

    /**
     * Turns every repeated element that occurs only once into a list with that one item, so that the {@code [*]} paths
     * of the keys resolve the same way for one and for several items. The payload itself is not changed.
     */
    @Nonnull
    static Map<String, Object> listRepeatedElements(@Nonnull Map<String, Object> payload,
                                                    @Nonnull List<WebhookProcessDataKey> keys) {
        var repeatedPaths = new HashSet<String>();
        for (var key : keys) {
            for (var end = key.path().indexOf("[*]"); end >= 0; end = key.path().indexOf("[*]", end + 1)) {
                repeatedPaths.add(key.path().substring(0, end + 3));
            }
        }

        @SuppressWarnings("unchecked")
        var listed = (Map<String, Object>) listRepeatedElements(payload, "", repeatedPaths);
        return listed;
    }

    @Nullable
    private static Object listRepeatedElements(@Nullable Object value,
                                               @Nonnull String path,
                                               @Nonnull Set<String> repeatedPaths) {
        if (!(value instanceof Map<?, ?> map)) {
            return value;
        }

        var listed = new LinkedHashMap<String, Object>();
        map.forEach((key, child) -> {
            var childPath = join(path, String.valueOf(key));
            var itemPath = childPath + "[*]";
            if (!repeatedPaths.contains(itemPath)) {
                listed.put(String.valueOf(key), listRepeatedElements(child, childPath, repeatedPaths));
            } else if (child == null) {
                listed.put(String.valueOf(key), null);
            } else {
                var items = new ArrayList<>();
                for (var item : child instanceof List<?> list ? list : List.of(child)) {
                    items.add(listRepeatedElements(item, itemPath, repeatedPaths));
                }
                listed.put(String.valueOf(key), items);
            }
        });
        return listed;
    }

    private static void collectElement(@Nonnull Definitions definitions,
                                       @Nonnull Element declaration,
                                       @Nonnull String parentPath,
                                       @Nonnull Map<String, WebhookProcessDataKey> keys,
                                       int depth) {
        var element = declaration.hasAttribute("ref")
                ? definitions.elements.get(localName(declaration.getAttribute("ref")))
                : declaration;
        if (element == null || depth > MAX_DEPTH) {
            return;
        }

        var name = element.getAttribute("name");
        var path = join(parentPath, name);
        var maxOccurs = declaration.getAttribute("maxOccurs");
        var repeated = "unbounded".equals(maxOccurs) || (!maxOccurs.isEmpty() && !"0".equals(maxOccurs) && !"1".equals(maxOccurs));

        var keyCount = keys.size();
        collectElementContent(definitions, element, repeated ? path + "[*]" : path, keys, depth + 1);
        if (keys.size() == keyCount) {
            keys.putIfAbsent(path, new WebhookProcessDataKey(path, name, documentation(element)));
        }
    }

    private static void collectElementContent(@Nonnull Definitions definitions,
                                              @Nonnull Element element,
                                              @Nonnull String path,
                                              @Nonnull Map<String, WebhookProcessDataKey> keys,
                                              int depth) {
        var complexType = firstChild(element, "complexType");
        if (complexType == null && element.hasAttribute("type")) {
            complexType = definitions.complexTypes.get(localName(element.getAttribute("type")));
        }
        if (complexType != null) {
            collectComplexType(definitions, complexType, path, keys, depth);
        }
    }

    private static void collectComplexType(@Nonnull Definitions definitions,
                                           @Nonnull Element complexType,
                                           @Nonnull String path,
                                           @Nonnull Map<String, WebhookProcessDataKey> keys,
                                           int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }

        var simpleContent = firstChild(complexType, "simpleContent");
        if (simpleContent != null) {
            var keyCount = keys.size();
            for (var derivation : children(simpleContent)) {
                collectAttributes(definitions, derivation, path, keys);
            }
            // Without attributes the element converts to its plain text, which the caller records as the element.
            if (keys.size() > keyCount) {
                keys.putIfAbsent(join(path, TEXT_KEY), new WebhookProcessDataKey(join(path, TEXT_KEY), TEXT_KEY, null));
            }
            return;
        }

        var complexContent = firstChild(complexType, "complexContent");
        if (complexContent != null) {
            for (var derivation : children(complexContent)) {
                var base = definitions.complexTypes.get(localName(derivation.getAttribute("base")));
                if ("extension".equals(derivation.getLocalName()) && base != null) {
                    collectComplexType(definitions, base, path, keys, depth + 1);
                }
                collectParticles(definitions, derivation, path, keys, depth + 1);
                collectAttributes(definitions, derivation, path, keys);
            }
            return;
        }

        collectParticles(definitions, complexType, path, keys, depth + 1);
        collectAttributes(definitions, complexType, path, keys);
    }

    private static void collectParticles(@Nonnull Definitions definitions,
                                         @Nonnull Element parent,
                                         @Nonnull String path,
                                         @Nonnull Map<String, WebhookProcessDataKey> keys,
                                         int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }

        for (var child : children(parent)) {
            switch (child.getLocalName()) {
                case "element" -> collectElement(definitions, child, path, keys, depth + 1);
                case "sequence", "choice", "all" -> collectParticles(definitions, child, path, keys, depth + 1);
                case "group" -> {
                    var group = child.hasAttribute("ref") ? definitions.groups.get(localName(child.getAttribute("ref"))) : child;
                    if (group != null) {
                        collectParticles(definitions, group, path, keys, depth + 1);
                    }
                }
                default -> {
                }
            }
        }
    }

    private static void collectAttributes(@Nonnull Definitions definitions,
                                          @Nonnull Element parent,
                                          @Nonnull String path,
                                          @Nonnull Map<String, WebhookProcessDataKey> keys) {
        for (var child : children(parent)) {
            if ("attribute".equals(child.getLocalName())) {
                var name = child.hasAttribute("ref") ? localName(child.getAttribute("ref")) : child.getAttribute("name");
                if (!name.isEmpty()) {
                    keys.putIfAbsent(join(path, name), new WebhookProcessDataKey(join(path, name), name, documentation(child)));
                }
            } else if ("attributeGroup".equals(child.getLocalName())) {
                var group = definitions.attributeGroups.get(localName(child.getAttribute("ref")));
                if (group != null && group != parent) {
                    collectAttributes(definitions, group, path, keys);
                }
            }
        }
    }

    @Nullable
    private static String documentation(@Nonnull Element declaration) {
        var annotation = firstChild(declaration, "annotation");
        var documentation = annotation == null ? null : firstChild(annotation, "documentation");
        var text = documentation == null ? null : documentation.getTextContent().strip();
        return text == null || text.isEmpty() ? null : text;
    }

    @Nonnull
    private static String join(@Nonnull String path, @Nonnull String name) {
        return path.isEmpty() ? name : path + "." + name;
    }

    @Nonnull
    private static String localName(@Nonnull String qualifiedName) {
        return qualifiedName.substring(qualifiedName.indexOf(':') + 1);
    }

    @Nullable
    private static Element firstChild(@Nonnull Element parent, @Nonnull String localName) {
        return children(parent).stream()
                .filter(child -> localName.equals(child.getLocalName()))
                .findFirst()
                .orElse(null);
    }

    @Nonnull
    private static List<Element> children(@Nonnull Element parent) {
        var children = new ArrayList<Element>();
        for (var node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && XSD_NAMESPACE.equals(element.getNamespaceURI())) {
                children.add(element);
            }
        }
        return children;
    }

    @Nonnull
    private static XMLReader createReader() throws SAXException {
        try {
            var factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature(DISALLOW_DOCTYPE_FEATURE, true);
            return factory.newSAXParser().getXMLReader();
        } catch (ParserConfigurationException e) {
            throw new SAXException(e);
        }
    }

    @Nonnull
    private static org.w3c.dom.Document parseSchema(@Nonnull String xsd) throws ParserConfigurationException, SAXException, IOException {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature(DISALLOW_DOCTYPE_FEATURE, true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xsd)));
    }

    /**
     * The named top-level components of a schema.
     */
    private static final class Definitions {
        private final Map<String, Element> elements = new LinkedHashMap<>();
        private final Map<String, Element> complexTypes = new HashMap<>();
        private final Map<String, Element> groups = new HashMap<>();
        private final Map<String, Element> attributeGroups = new HashMap<>();

        private Definitions(@Nonnull Element schema) {
            for (var child : children(schema)) {
                var name = child.getAttribute("name");
                switch (child.getLocalName()) {
                    case "element" -> elements.put(name, child);
                    case "complexType" -> complexTypes.put(name, child);
                    case "group" -> groups.put(name, child);
                    case "attributeGroup" -> attributeGroups.put(name, child);
                    default -> {
                    }
                }
            }
        }
    }
}
