import java.util.*; import java.util.regex.*;
class Json {
  static String of(Object o) {
    if (o == null) return "null";
    if (o instanceof String s) return quote(s);
    if (o instanceof Double d) return d.isNaN() || d.isInfinite() ? "null" : (d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf(d.longValue()) : String.format(Locale.ROOT, "%.2f", d));
    if (o instanceof Number || o instanceof Boolean) return o.toString();
    if (o instanceof Map<?, ?> m) { StringJoiner j = new StringJoiner(",", "{", "}"); m.forEach((k, v) -> j.add(quote(k.toString()) + ":" + of(v))); return j.toString(); }
    if (o instanceof Collection<?> c) { StringJoiner j = new StringJoiner(",", "[", "]"); for (Object x : c) j.add(of(x)); return j.toString(); }
    if (o instanceof double[] a) { StringJoiner j = new StringJoiner(",", "[", "]"); for (double x : a) j.add(of(x)); return j.toString(); }
    return quote(o.toString());
  }
  static String quote(String s) {
    StringBuilder b = new StringBuilder("\"");
    for (char c : s.toCharArray()) switch (c) { case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\"); case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t");
      default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); } }
    return b.append('"').toString();
  }
  static String field(String json, String key) {
    Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
    if (!m.find()) throw new IllegalArgumentException("'" + key + "' नहीं मिला");
    String s = m.group(1); StringBuilder b = new StringBuilder();
    for (int i = 0; i < s.length(); i++) { char c = s.charAt(i);
      if (c != '\\' || i + 1 >= s.length()) { b.append(c); continue; }
      char n = s.charAt(++i);
      switch (n) { case 'n' -> b.append('\n'); case 't' -> b.append('\t'); case 'r' -> b.append('\r'); case 'u' -> { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; } default -> b.append(n); } }
    return b.toString();
  }
}
