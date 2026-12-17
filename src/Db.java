import java.nio.file.*; import java.security.*; import java.security.spec.*; import java.sql.*; import java.time.*; import java.util.*; import javax.crypto.*; import javax.crypto.spec.*;
class Db {
  static Connection c;
  static synchronized void init() throws Exception {
    String dir = System.getenv().getOrDefault("VYAPARIQ_DATA", "data"); Files.createDirectories(Path.of(dir)); Class.forName("org.h2.Driver");
    c = DriverManager.getConnection("jdbc:h2:file:" + Path.of(dir).toAbsolutePath() + "/vyapariq", "sa", ""); Runtime.getRuntime().addShutdownHook(new Thread(() -> { try { c.close(); } catch (Exception e) {} }));
    try (Statement s = c.createStatement()) {
      s.execute("CREATE TABLE IF NOT EXISTS shops(id BIGINT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(200) NOT NULL, email VARCHAR(200) NOT NULL UNIQUE, salt VARCHAR(64), pw VARCHAR(128), created TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
      s.execute("CREATE TABLE IF NOT EXISTS sessions(token VARCHAR(80) PRIMARY KEY, shop_id BIGINT NOT NULL, created TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
      s.execute("CREATE TABLE IF NOT EXISTS sales(id BIGINT AUTO_INCREMENT PRIMARY KEY, shop_id BIGINT NOT NULL, dt DATE NOT NULL, product VARCHAR(200) NOT NULL, qty DOUBLE NOT NULL, price DOUBLE NOT NULL)");
      s.execute("CREATE TABLE IF NOT EXISTS purchases(id BIGINT AUTO_INCREMENT PRIMARY KEY, shop_id BIGINT NOT NULL, dt DATE NOT NULL, product VARCHAR(200) NOT NULL, supplier VARCHAR(200), qty DOUBLE NOT NULL, cost DOUBLE NOT NULL)");
      s.execute("CREATE TABLE IF NOT EXISTS stock(shop_id BIGINT NOT NULL, product VARCHAR(200) NOT NULL, qty DOUBLE NOT NULL, PRIMARY KEY(shop_id, product))");
      s.execute("CREATE TABLE IF NOT EXISTS feedback(id BIGINT AUTO_INCREMENT PRIMARY KEY, shop_id BIGINT NOT NULL, k VARCHAR(300), useful BOOLEAN, created TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
      s.execute("CREATE INDEX IF NOT EXISTS ix_sales ON sales(shop_id, dt)"); s.execute("CREATE INDEX IF NOT EXISTS ix_pur ON purchases(shop_id, dt)");
    }
  }
  static int exec(String sql, Object... a) throws SQLException { try (PreparedStatement p = c.prepareStatement(sql)) { for (int i = 0; i < a.length; i++) p.setObject(i + 1, a[i]); return p.executeUpdate(); } }
  static String hash(String pw, String saltHex) throws Exception {
    return HexFormat.of().formatHex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pw.toCharArray(), HexFormat.of().parseHex(saltHex), 120000, 256)).getEncoded());
  }
  static String rnd(int n) { byte[] b = new byte[n]; new SecureRandom().nextBytes(b); return HexFormat.of().formatHex(b); }
  static synchronized void createShop(String name, String email, String pw) throws Exception {
    if (name.isBlank() || !email.contains("@") || pw.length() < 6) throw new IllegalArgumentException("नाम, सही email और कम से कम 6 अक्षर का password चाहिए");
    String salt = rnd(16);
    try { exec("INSERT INTO shops(name,email,salt,pw) VALUES(?,?,?,?)", name.trim(), email.trim().toLowerCase(), salt, hash(pw, salt)); }
    catch (SQLIntegrityConstraintViolationException e) { throw new IllegalArgumentException("इस email से account पहले से है"); }
  }
  static synchronized String login(String email, String pw) throws Exception {
    try (PreparedStatement p = c.prepareStatement("SELECT salt,pw FROM shops WHERE email=?")) { p.setString(1, email.trim().toLowerCase()); ResultSet r = p.executeQuery();
      if (!r.next() || !MessageDigest.isEqual(hash(pw, r.getString(1)).getBytes(), r.getString(2).getBytes())) throw new IllegalArgumentException("email या password गलत है"); }
    String tok = rnd(32); exec("INSERT INTO sessions(token,shop_id) SELECT ?, id FROM shops WHERE email=?", tok, email.trim().toLowerCase()); return tok;
  }
  static synchronized Map<String, Object> shopByToken(String tok) throws SQLException {
    try (PreparedStatement p = c.prepareStatement("SELECT s.id, s.name FROM sessions t JOIN shops s ON s.id=t.shop_id WHERE t.token=? AND t.created > DATEADD('DAY',-30,CURRENT_TIMESTAMP)")) {
      p.setString(1, tok); ResultSet r = p.executeQuery(); if (!r.next()) return null; Map<String, Object> m = new LinkedHashMap<>(); m.put("id", r.getLong(1)); m.put("name", r.getString(2)); return m; }
  }
  static synchronized List<Sale> sales(long sid) throws SQLException {
    List<Sale> o = new ArrayList<>(); try (PreparedStatement p = c.prepareStatement("SELECT dt,product,qty,price FROM sales WHERE shop_id=? ORDER BY dt")) { p.setLong(1, sid); ResultSet r = p.executeQuery();
      while (r.next()) o.add(new Sale(r.getDate(1).toLocalDate(), r.getString(2), r.getDouble(3), r.getDouble(4))); } return o;
  }
  static synchronized List<Purchase> purchases(long sid) throws SQLException {
    List<Purchase> o = new ArrayList<>(); try (PreparedStatement p = c.prepareStatement("SELECT dt,product,supplier,qty,cost FROM purchases WHERE shop_id=? ORDER BY dt")) { p.setLong(1, sid); ResultSet r = p.executeQuery();
      while (r.next()) o.add(new Purchase(r.getDate(1).toLocalDate(), r.getString(2), r.getString(3) == null ? "" : r.getString(3), r.getDouble(4), r.getDouble(5))); } return o;
  }
  static synchronized void saveSales(long sid, List<Sale> l, boolean replace) throws SQLException {
    c.setAutoCommit(false);
    try { if (replace) exec("DELETE FROM sales WHERE shop_id=?", sid);
      try (PreparedStatement p = c.prepareStatement("INSERT INTO sales(shop_id,dt,product,qty,price) VALUES(?,?,?,?,?)")) { for (Sale s : l) { p.setLong(1, sid); p.setObject(2, s.date()); p.setString(3, s.product()); p.setDouble(4, s.qty()); p.setDouble(5, s.price()); p.addBatch(); } p.executeBatch(); }
      c.commit(); } catch (SQLException e) { c.rollback(); throw e; } finally { c.setAutoCommit(true); }
  }
  static synchronized void savePurchases(long sid, List<Purchase> l, boolean replace) throws SQLException {
    c.setAutoCommit(false);
    try { if (replace) exec("DELETE FROM purchases WHERE shop_id=?", sid);
      try (PreparedStatement p = c.prepareStatement("INSERT INTO purchases(shop_id,dt,product,supplier,qty,cost) VALUES(?,?,?,?,?,?)")) { for (Purchase s : l) { p.setLong(1, sid); p.setObject(2, s.date()); p.setString(3, s.product()); p.setString(4, s.supplier()); p.setDouble(5, s.qty()); p.setDouble(6, s.cost()); p.addBatch(); } p.executeBatch(); }
      c.commit(); } catch (SQLException e) { c.rollback(); throw e; } finally { c.setAutoCommit(true); }
  }
  static synchronized void clear(long sid) throws SQLException { exec("DELETE FROM sales WHERE shop_id=?", sid); exec("DELETE FROM purchases WHERE shop_id=?", sid); exec("DELETE FROM stock WHERE shop_id=?", sid); }
  static synchronized List<Map<String, Object>> recent(String table, long sid, int n) throws SQLException {
    List<Map<String, Object>> out = new ArrayList<>();
    try (PreparedStatement p = c.prepareStatement("SELECT * FROM " + table + " WHERE shop_id=? ORDER BY dt DESC, id DESC LIMIT ?")) { p.setLong(1, sid); p.setInt(2, n); ResultSet r = p.executeQuery(); ResultSetMetaData md = r.getMetaData();
      while (r.next()) { Map<String, Object> m = new LinkedHashMap<>(); for (int i = 1; i <= md.getColumnCount(); i++) { String k = md.getColumnLabel(i).toLowerCase(); if (k.equals("id") || k.equals("shop_id")) continue; Object v = r.getObject(i); m.put(k, v instanceof java.util.Date || v instanceof LocalDate ? v.toString() : v); } out.add(m); } }
    return out;
  }
  static synchronized Map<String, Double> stock(long sid) throws SQLException {
    Map<String, Double> m = new HashMap<>(); try (PreparedStatement p = c.prepareStatement("SELECT product,qty FROM stock WHERE shop_id=?")) { p.setLong(1, sid); ResultSet r = p.executeQuery(); while (r.next()) m.put(r.getString(1), r.getDouble(2)); } return m;
  }
  static synchronized void setStock(long sid, String product, double qty) throws SQLException { exec("MERGE INTO stock(shop_id,product,qty) KEY(shop_id,product) VALUES(?,?,?)", sid, product, qty); }
  static synchronized void feedback(long sid, String key, boolean useful) throws SQLException { exec("INSERT INTO feedback(shop_id,k,useful) VALUES(?,?,?)", sid, key, useful); }
  static synchronized Map<String, Object> feedbackSummary(long sid) throws SQLException {
    long y = 0, n = 0; try (PreparedStatement p = c.prepareStatement("SELECT useful, COUNT(*) FROM feedback WHERE shop_id=? GROUP BY useful")) { p.setLong(1, sid); ResultSet r = p.executeQuery(); while (r.next()) { if (r.getBoolean(1)) y = r.getLong(2); else n = r.getLong(2); } }
    Map<String, Object> m = new LinkedHashMap<>(); m.put("useful", y); m.put("not_useful", n); m.put("useful_rate_pct", y + n > 0 ? Analytics.r2(y * 100.0 / (y + n)) : null); return m;
  }
}
