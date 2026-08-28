package com.sweagent.llm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;

/**
 * Minimal JSON Schema generator for the record types the agents ask for.
 *
 * <p>Replaces Pydantic's {@code model_json_schema()}. Deliberately hand-rolled
 * rather than pulling in jackson-module-jsonSchema: the type surface here is a
 * handful of flat records, and the generated schema is only a prompt hint, not a
 * validation contract -- Jackson does the actual binding on the way back.
 *
 * <p>Property names are emitted in snake_case to match the SNAKE_CASE naming
 * strategy configured on the application's ObjectMapper.
 */
final class JsonSchemaGenerator {

    private JsonSchemaGenerator() {
    }

    static String forType(Class<?> type, ObjectMapper mapper) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(schemaFor(type, mapper, 0));
        } catch (Exception e) {
            // A missing schema degrades prompt quality but must never fail the call.
            return "{\"type\":\"object\"}";
        }
    }

    private static ObjectNode schemaFor(Class<?> type, ObjectMapper mapper, int depth) {
        ObjectNode node = mapper.createObjectNode();

        if (depth > 5 || !type.isRecord()) {
            node.put("type", "object");
            return node;
        }

        node.put("type", "object");
        ObjectNode properties = node.putObject("properties");
        ArrayNode required = node.putArray("required");

        for (RecordComponent component : type.getRecordComponents()) {
            String name = toSnakeCase(component.getName());
            properties.set(name, describe(component.getGenericType(), component.getType(), mapper, depth));
            required.add(name);
        }
        return node;
    }

    private static ObjectNode describe(Type generic, Class<?> raw, ObjectMapper mapper, int depth) {
        ObjectNode node = mapper.createObjectNode();

        if (raw == String.class) {
            node.put("type", "string");
        } else if (raw == int.class || raw == Integer.class || raw == long.class || raw == Long.class) {
            node.put("type", "integer");
        } else if (raw == double.class || raw == Double.class || raw == float.class || raw == Float.class) {
            node.put("type", "number");
        } else if (raw == boolean.class || raw == Boolean.class) {
            node.put("type", "boolean");
        } else if (raw.isEnum()) {
            node.put("type", "string");
            ArrayNode values = node.putArray("enum");
            for (Object constant : raw.getEnumConstants()) {
                values.add(enumValue(constant));
            }
        } else if (Collection.class.isAssignableFrom(raw)) {
            node.put("type", "array");
            Class<?> element = elementType(generic);
            node.set("items", element == null
                    ? mapper.createObjectNode().put("type", "string")
                    : describe(element, element, mapper, depth + 1));
        } else if (Map.class.isAssignableFrom(raw)) {
            node.put("type", "object");
        } else if (raw.isRecord()) {
            return schemaFor(raw, mapper, depth + 1);
        } else {
            node.put("type", "string");
        }
        return node;
    }

    /** Prefer the enum's wire value (its @JsonValue accessor) over the constant name. */
    private static String enumValue(Object constant) {
        try {
            var method = constant.getClass().getMethod("value");
            Object result = method.invoke(constant);
            if (result instanceof String s) {
                return s;
            }
        } catch (ReflectiveOperationException ignored) {
            // Fall through to the constant name.
        }
        return constant.toString();
    }

    private static Class<?> elementType(Type generic) {
        if (generic instanceof ParameterizedType parameterized) {
            Type[] args = parameterized.getActualTypeArguments();
            if (args.length > 0 && args[0] instanceof Class<?> cls) {
                return cls;
            }
        }
        return null;
    }

    static String toSnakeCase(String camel) {
        StringBuilder out = new StringBuilder(camel.length() + 4);
        for (int i = 0; i < camel.length(); i++) {
            char c = camel.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) {
                    out.append('_');
                }
                out.append(Character.toLowerCase(c));
            } else {
                out.append(c);
            }
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }
}
