import com.sun.net.httpserver.*; import java.io.*; import java.net.InetSocketAddress; import java.nio.charset.StandardCharsets; import java.nio.file.*; import java.util.*; import java.util.concurrent.Executors;
public class Main {
  static final String JSON = "application/json; charset=utf-8";
  public static void main(String[] args) throws Exception {
    Db.init(); int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
    HttpServer s = HttpServer.create(new InetSocketAddress(port), 0); s.createContext("/", Main::handle); s.setExecutor(Executors.newFixedThreadPool(8)); s.start();
    System.out.println("VyaparIQ AI Pro running: http://localhost:" + port);
  }
  static void handle(HttpExchange x) throws IOException {
    try {
      String p = x.getRequestURI().getPath(), m = x.getRequestMethod(), q = Objects.toString(x.getRequestURI().getQuery(), ""), body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8); Object out;
      if (p.equals("/")) { send(x, 200, "text/html; charset=utf-8", Files.readString(Path.of("static/index.html"))); return; }
      if (p.equals("/api/signup")) { Db.createShop(Json.field(body, "name"), Json.field(body, "email"), Json.field(body, "password")); out = Map.of("token", Db.login(Json.field(body, "email"), Json.field(body, "password"))); }
      else if (p.equals("/api/login")) out = Map.of("token", Db.login(Json.field(body, "email"), Json.field(body, "password")));
      else {
        String h = x.getRequestHeaders().getFirst("Authorization"); Map<String, Object> shop = h != null && h.startsWith("Bearer ") ? Db.shopByToken(h.substring(7)) : null;
        if (shop == null) { send(x, 401, JSON, Json.of(Map.of("detail", "पहले login करें"))); return; }
        out = route(p, m, q, body, (Long) shop.get("id"), shop);
      }
      send(x, 200, JSON, Json.of(out));
    } catch (IllegalArgumentException e) { send(x, 400, JSON, Json.of(Map.of("detail", String.valueOf(e.getMessage()))));
    } catch (Exception e) { e.printStackTrace(); send(x, 500, JSON, Json.of(Map.of("detail", "server error: " + e))); }
  }
  static double num(String body, String k) { try { double v = Double.parseDouble(Json.field(body, k).trim()); if (v <= 0) throw new NumberFormatException(); return v; } catch (NumberFormatException e) { throw new IllegalArgumentException(k + " 0 से बड़ी संख्या होनी चाहिए"); } }
  static String text(String body, String k) { String v = Json.field(body, k).trim(); if (v.isEmpty()) throw new IllegalArgumentException(k + " लिखें"); return v; }
  static Object route(String p, String m, String q, String body, long sid, Map<String, Object> shop) throws Exception {
    if (p.equals("/api/me")) return shop;
    if (p.startsWith("/api/upload/") && m.equals("POST")) { String k = p.substring(12); boolean app = q.contains("mode=append");
      if (k.equals("sales")) { var l = Csv.parseSales(body); Db.saveSales(sid, l, !app); return Map.of("rows", l.size()); }
      if (k.equals("purchases")) { var l = Csv.parsePurchases(body); Db.savePurchases(sid, l, !app); return Map.of("rows", l.size()); }
      throw new IllegalArgumentException("kind sales या purchases होना चाहिए"); }
    switch (p) {
      case "/api/sale": Db.saveSales(sid, List.of(new Sale(Csv.date(text(body, "date")), text(body, "product"), num(body, "qty"), num(body, "price"))), false); return Map.of("ok", true);
      case "/api/purchase": Db.savePurchases(sid, List.of(new Purchase(Csv.date(text(body, "date")), text(body, "product"), text(body, "supplier"), num(body, "qty"), num(body, "cost"))), false); return Map.of("ok", true);
      case "/api/records": return Map.of("sales", Db.recent("sales", sid, 12), "purchases", Db.recent("purchases", sid, 12));
      case "/api/demo": { String[] d = Csv.demo(); Db.saveSales(sid, Csv.parseSales(d[0]), true); Db.savePurchases(sid, Csv.parsePurchases(d[1]), true); Db.exec("DELETE FROM stock WHERE shop_id=?", sid); return Map.of("ok", true); }
      case "/api/clear": Db.clear(sid); return Map.of("ok", true);
      case "/api/dashboard": { var s = Db.sales(sid); var pu = Db.purchases(sid); return Analytics.dashboard(s, pu, Analytics.alerts(s, pu).size()); }
      case "/api/forecast": return Analytics.forecastWithStock(Db.sales(sid), Db.purchases(sid), Db.stock(sid));
      case "/api/alerts": return Analytics.alerts(Db.sales(sid), Db.purchases(sid));
      case "/api/evaluate": return Analytics.evaluate(Db.sales(sid));
      case "/api/ask": return Analytics.ask(text(body, "question"), Db.sales(sid), Db.purchases(sid));
      case "/api/stock": Db.setStock(sid, text(body, "product"), Double.parseDouble(Json.field(body, "qty").trim())); return Map.of("ok", true);
      case "/api/feedback": if (m.equals("POST")) { Db.feedback(sid, text(body, "key"), Json.field(body, "useful").equals("true")); return Map.of("ok", true); } return Db.feedbackSummary(sid);
      default: throw new IllegalArgumentException("अज्ञात request: " + p);
    }
  }
  static void send(HttpExchange x, int code, String type, String body) throws IOException {
    byte[] b = body.getBytes(StandardCharsets.UTF_8); x.getResponseHeaders().set("Content-Type", type); x.sendResponseHeaders(code, b.length); try (OutputStream o = x.getResponseBody()) { o.write(b); }
  }
}
