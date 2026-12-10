package br.com.healplus.intake.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Payload sintético de intake (fixture {@code intake_payload} do projeto Python). */
public final class Payloads {

    public static final ObjectMapper MAPPER = new ObjectMapper();

    private Payloads() {
    }

    /** Parameters completo com uma fotografia JPEG real 64x48 em sRGB. */
    public static ObjectNode intake() {
        try (InputStream input = Payloads.class.getResourceAsStream("/fixtures/intake-payload.json")) {
            ObjectNode payload = (ObjectNode) MAPPER.readTree(input);
            ObjectNode media = media(payload);
            media.put("width", 64);
            media.put("height", 48);
            media.set("content", TestImages.attachment(TestImages.jpeg()));
            return payload;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public static ObjectNode bundle(JsonNode payload) {
        return (ObjectNode) payload.get("parameter").get(0).get("resource");
    }

    public static ArrayNode entries(JsonNode payload) {
        return (ArrayNode) bundle(payload).get("entry");
    }

    public static List<ObjectNode> resources(JsonNode bundle) {
        List<ObjectNode> resources = new ArrayList<>();
        bundle.get("entry").forEach(entry -> resources.add((ObjectNode) entry.get("resource")));
        return resources;
    }

    public static ObjectNode media(JsonNode payload) {
        return ofType(payload, "Media");
    }

    public static ObjectNode ofType(JsonNode payload, String resourceType) {
        return resources(bundle(payload)).stream()
                .filter(resource -> resourceType.equals(resource.path("resourceType").asText()))
                .findFirst().orElseThrow();
    }

    public static ObjectNode entryWithId(JsonNode payload, String id) {
        for (JsonNode entry : entries(payload)) {
            if (id.equals(entry.get("resource").path("id").asText())) {
                return (ObjectNode) entry;
            }
        }
        throw new IllegalArgumentException(id);
    }

    public static ObjectNode resourceWithId(JsonNode payload, String id) {
        return (ObjectNode) entryWithId(payload, id).get("resource");
    }

    /** Visita todos os objetos JSON recursivamente. */
    public static void walk(JsonNode node, Consumer<ObjectNode> visitor) {
        if (node instanceof ObjectNode object) {
            visitor.accept(object);
            List<JsonNode> children = new ArrayList<>();
            object.properties().forEach((Map.Entry<String, JsonNode> entry) -> children.add(entry.getValue()));
            children.forEach(child -> walk(child, visitor));
        } else if (node instanceof ArrayNode array) {
            array.forEach(child -> walk(child, visitor));
        }
    }

    public static String json(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    public static JsonNode parse(byte[] body) {
        try {
            return MAPPER.readTree(body);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
