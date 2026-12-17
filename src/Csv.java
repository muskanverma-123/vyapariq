import java.io.*; import java.nio.file.*; import java.time.*; import java.time.format.DateTimeFormatter; import java.util.*;
record Sale(LocalDate date, String product, double qty, double price) {}
record Purchase(LocalDate date, String product, String supplier, double qty, double cost) {}
class Csv {
  static List<String[]> rows(String csv, String... need) {
    String[] lines = csv.replace("\r", "").split("\n");
    if (lines.length < 2) throw new IllegalArgumentException("CSV खाली है");
    List<String> h = new ArrayList<>(); for (String c : lines[0].split(",")) h.add(c.trim().toLowerCase().replace("\uFEFF", ""));
    int[] ix = new int[need.length];
    for (int i = 0; i < need.length; i++) { ix[i] = h.indexOf(need[i]); if (ix[i] < 0) throw new IllegalArgumentException("column नहीं मिला: " + need[i] + " (चाहिए: " + String.join(",", need) + ")"); }
    List<String[]> out = new ArrayList<>();
    for (int l = 1; l < lines.length; l++) { if (lines[l].isBlank()) continue; String[] c = lines[l].split(",", -1); String[] r = new String[need.length];
      for (int i = 0; i < need.length; i++) r[i] = ix[i] < c.length ? c[ix[i]].trim() : ""; out.add(r); }
    return out;
  }
  static LocalDate date(String s) {
    for (String f : List.of("yyyy-MM-dd", "dd-MM-yyyy", "dd/MM/yyyy")) try { return LocalDate.parse(s, DateTimeFormatter.ofPattern(f)); } catch (Exception e) {}
    throw new IllegalArgumentException("तारीख़ समझ नहीं आई: " + s + " (yyyy-MM-dd लिखें)");
  }
  static List<Sale> parseSales(String csv) {
    List<Sale> o = new ArrayList<>(); int i = 1;
    for (String[] r : rows(csv, "date", "product", "qty", "price")) { i++; try { o.add(new Sale(date(r[0]), r[1], Double.parseDouble(r[2]), Double.parseDouble(r[3]))); } catch (NumberFormatException e) { throw new IllegalArgumentException("पंक्ति " + i + " में संख्या गलत है"); } }
    return o;
  }
  static List<Purchase> parsePurchases(String csv) {
    List<Purchase> o = new ArrayList<>(); int i = 1;
    for (String[] r : rows(csv, "date", "product", "supplier", "qty", "cost")) { i++; try { o.add(new Purchase(date(r[0]), r[1], r[2], Double.parseDouble(r[3]), Double.parseDouble(r[4]))); } catch (NumberFormatException e) { throw new IllegalArgumentException("पंक्ति " + i + " में संख्या गलत है"); } }
    return o;
  }
  static int poisson(Random r, double lam) { double L = Math.exp(-lam), p = 1; int k = 0; do { k++; p *= r.nextDouble(); } while (p > L); return k - 1; }
  static String[] demo() {
    Random r = new Random(1); LocalDate end = LocalDate.now();
    Map<String, double[]> P = new LinkedHashMap<>();
    P.put("Biscuit", new double[]{30, 10, 7.5}); P.put("Rice 5kg", new double[]{18, 290, 255}); P.put("Oil 1L", new double[]{14, 150, 130}); P.put("Tea 250g", new double[]{10, 120, 98});
    P.put("Soap", new double[]{16, 22, 20}); P.put("Namkeen", new double[]{12, 20, 14}); P.put("Maggi", new double[]{20, 14, 11.5}); P.put("Old Sauce", new double[]{4, 80, 60});
    StringBuilder s = new StringBuilder("date,product,qty,price\n"), b = new StringBuilder("date,product,supplier,qty,cost\n");
    for (var e : P.entrySet()) {
      String p = e.getKey(); double base = e.getValue()[0], price = e.getValue()[1], cost = e.getValue()[2]; boolean old = p.equals("Old Sauce");
      for (int i = 0; i < 280; i++) { if (old && i > 235) continue; LocalDate d = end.minusDays(279 - i);
        double lam = base * (1 + .3 * Math.sin(2 * Math.PI * (d.getDayOfWeek().getValue() - 1) / 7.0)) * (p.equals("Biscuit") && i > 250 ? 1.4 : 1);
        s.append(String.format(Locale.ROOT, "%s,%s,%d,%.2f\n", d, p, poisson(r, lam), p.equals("Soap") && i > 250 ? 20.8 : price)); }
      for (int j = 0; j * 7 < 280; j++) { LocalDate d = end.minusDays(279 - j * 7L); if (old && d.isAfter(end.minusDays(50))) continue;
        String sup = j % 2 == 0 ? "Gupta Traders" : "Sharma Wholesale";
        double c = cost * (1 + r.nextGaussian() * .015) * (p.equals("Oil 1L") && sup.startsWith("Gupta") && d.isAfter(end.minusDays(14)) ? 1.18 : 1);
        b.append(String.format(Locale.ROOT, "%s,%s,%s,%d,%.2f\n", d, p, sup, (int) (base * 7 * (old ? 2 : 1.1)), c)); }
    }
    return new String[]{s.toString(), b.toString()};
  }
}
