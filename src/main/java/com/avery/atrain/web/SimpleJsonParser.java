package com.avery.atrain.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 輕量級純 Java JSON 解析器（支援 Object / Array / String / Number / Boolean / Null）。
 * 專供 Web 編輯器 API 請求解析使用，無需額外第三方依賴。
 */
public final class SimpleJsonParser {

    private final String src;
    private int pos;

    private SimpleJsonParser(String src) {
        this.src = src;
        this.pos = 0;
    }

    public static Object parse(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("JSON 内容不可為空");
        }
        SimpleJsonParser parser = new SimpleJsonParser(json);
        Object val = parser.readValue(0);
        parser.skipWhitespace();
        if (parser.pos < parser.src.length()) {
            throw new IllegalArgumentException("JSON 結尾有多餘字元於位置 " + parser.pos);
        }
        return val;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String json) {
        Object val = parse(json);
        if (!(val instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("預期 JSON 根節點為 Object");
        }
        return (Map<String, Object>) map;
    }

    private Object readValue(int depth) {
        if (depth > 32) {
            throw new IllegalArgumentException("JSON 巢狀層數過深");
        }
        skipWhitespace();
        if (pos >= src.length()) {
            throw new IllegalArgumentException("未預期的 JSON 結尾");
        }
        char ch = src.charAt(pos);
        return switch (ch) {
            case '{' -> readObject(depth + 1);
            case '[' -> readArray(depth + 1);
            case '"' -> readString();
            case 't', 'f' -> readBoolean();
            case 'n' -> readNull();
            default -> {
                if (ch == '-' || (ch >= '0' && ch <= '9')) {
                    yield readNumber();
                }
                throw new IllegalArgumentException("無效的 JSON 字元 '" + ch + "' 於位置 " + pos);
            }
        };
    }

    private Map<String, Object> readObject(int depth) {
        pos++; // '{'
        Map<String, Object> map = new LinkedHashMap<>();
        skipWhitespace();
        if (pos < src.length() && src.charAt(pos) == '}') {
            pos++;
            return map;
        }
        while (pos < src.length()) {
            skipWhitespace();
            if (pos >= src.length() || src.charAt(pos) != '"') {
                throw new IllegalArgumentException("預期物件鍵名於位置 " + pos);
            }
            String key = readString();
            skipWhitespace();
            if (pos >= src.length() || src.charAt(pos) != ':') {
                throw new IllegalArgumentException("預期 ':' 於位置 " + pos);
            }
            pos++;
            Object value = readValue(depth);
            map.put(key, value);
            skipWhitespace();
            if (pos >= src.length()) {
                throw new IllegalArgumentException("物件未正確閉合");
            }
            char next = src.charAt(pos);
            if (next == '}') {
                pos++;
                return map;
            }
            if (next != ',') {
                throw new IllegalArgumentException("預期 ',' 或 '}' 於位置 " + pos);
            }
            pos++;
        }
        throw new IllegalArgumentException("物件未正確閉合");
    }

    private List<Object> readArray(int depth) {
        pos++; // '['
        List<Object> list = new ArrayList<>();
        skipWhitespace();
        if (pos < src.length() && src.charAt(pos) == ']') {
            pos++;
            return list;
        }
        while (pos < src.length()) {
            list.add(readValue(depth));
            skipWhitespace();
            if (pos >= src.length()) {
                throw new IllegalArgumentException("陣列未正確閉合");
            }
            char next = src.charAt(pos);
            if (next == ']') {
                pos++;
                return list;
            }
            if (next != ',') {
                throw new IllegalArgumentException("預期 ',' 或 ']' 於位置 " + pos);
            }
            pos++;
        }
        throw new IllegalArgumentException("陣列未正確閉合");
    }

    private String readString() {
        pos++; // '"'
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char ch = src.charAt(pos++);
            if (ch == '"') {
                return sb.toString();
            }
            if (ch == '\\') {
                if (pos >= src.length()) {
                    throw new IllegalArgumentException("未預期的字串跳脫結尾");
                }
                char esc = src.charAt(pos++);
                switch (esc) {
                    case '"', '\\', '/' -> sb.append(esc);
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > src.length()) {
                            throw new IllegalArgumentException("無效的 Unicode 跳脫");
                        }
                        String hex = src.substring(pos, pos + 4);
                        pos += 4;
                        sb.append((char) Integer.parseInt(hex, 16));
                    }
                    default -> throw new IllegalArgumentException("不支援的跳脫字元 \\" + esc);
                }
            } else {
                sb.append(ch);
            }
        }
        throw new IllegalArgumentException("字串未閉合");
    }

    private Boolean readBoolean() {
        if (src.startsWith("true", pos)) {
            pos += 4;
            return Boolean.TRUE;
        }
        if (src.startsWith("false", pos)) {
            pos += 5;
            return Boolean.FALSE;
        }
        throw new IllegalArgumentException("無效的布林值於位置 " + pos);
    }

    private Object readNull() {
        if (src.startsWith("null", pos)) {
            pos += 4;
            return null;
        }
        throw new IllegalArgumentException("無效的 null 於位置 " + pos);
    }

    private Number readNumber() {
        int start = pos;
        if (src.charAt(pos) == '-') pos++;
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        boolean isFloat = false;
        if (pos < src.length() && src.charAt(pos) == '.') {
            isFloat = true;
            pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            isFloat = true;
            pos++;
            if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        String numStr = src.substring(start, pos);
        return isFloat ? Double.parseDouble(numStr) : Long.parseLong(numStr);
    }

    private void skipWhitespace() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                pos++;
            } else {
                break;
            }
        }
    }
}
