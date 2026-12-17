import java.net.URI; import java.net.http.*; import java.time.*; import java.time.temporal.*; import java.util.*; import java.util.stream.*;
class Analytics {
  record Cfg(int type, double a, double b, double mae) {}
  record Pred(double lo, double m, double hi, String method) {}
  static final Locale L = Locale.ROOT;
  static double r2(double x) { return Math.round(x * 100) / 100.0; }
  static LocalDate wk(LocalDate d) { return d.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)); }
  static double mean(double[] s, int a, int b) { double t = 0; for (int i = a; i < b; i++) t += s[i]; return b > a ? t / (b - a) : 0; }
  static double sd(double[] s, int a, int b) { double m = mean(s, a, b), t = 0; for (int i = a; i < b; i++) t += (s[i] - m) * (s[i] - m); return b > a ? Math.sqrt(t / (b - a)) : 0; }
  static double median(List<Double> v) { List<Double> c = new ArrayList<>(v); Collections.sort(c); int n = c.size(); return n % 2 == 1 ? c.get(n / 2) : (c.get(n / 2 - 1) + c.get(n / 2)) / 2; }
  static double q(List<Double> sorted, double p) { if (sorted.isEmpty()) return 0; double pos = p * (sorted.size() - 1); int i = (int) Math.floor(pos); double f = pos - i; return i + 1 < sorted.size() ? sorted.get(i) * (1 - f) + sorted.get(i + 1) * f : sorted.get(i); }

  static double[] weekly(List<Sale> sales, String p) {
    TreeMap<LocalDate, Double> m = new TreeMap<>();
    for (Sale s : sales) if (s.product().equals(p)) m.merge(wk(s.date()), s.qty(), Double::sum);
    if (m.isEmpty()) return new double[0];
    LocalDate a = m.firstKey(); double[] r = new double[(int) ChronoUnit.WEEKS.between(a, m.lastKey()) + 1];
    m.forEach((k, v) -> r[(int) ChronoUnit.WEEKS.between(a, k)] = v); return r;
  }
  // type 0 = moving average(4), 1 = simple exp. smoothing, 2 = damped Holt. f[t] = one-step forecast of s[t]; f[n] = next week
  static double[] run(double[] s, int type, double a, double bb) {
    int n = s.length; double[] f = new double[n + 1]; f[0] = s[0];
    if (type == 0) { for (int t = 1; t <= n; t++) { int from = Math.max(0, t - 4); f[t] = mean(s, from, t); } return f; }
    double l = s[0], b = 0, phi = type == 1 ? 0 : 0.9; f[1] = l;
    for (int t = 1; t < n; t++) { double pl = l; l = a * s[t] + (1 - a) * (l + phi * b); b = bb * (l - pl) + (1 - bb) * phi * b; f[t + 1] = l + phi * b; }
    return f;
  }
  static Cfg best(double[] s) {
    List<double[]> c = new ArrayList<>(); c.add(new double[]{0, 0, 0});
    for (int i = 1; i <= 9; i++) c.add(new double[]{1, i / 10.0, 0});
    for (double a : new double[]{.2, .4, .6}) for (double b : new double[]{.1, .3}) c.add(new double[]{2, a, b});
    Cfg best = null;
    for (double[] k : c) { double[] f = run(s, (int) k[0], k[1], k[2]); double e = 0; for (int t = 4; t < s.length; t++) e += Math.abs(s[t] - f[t]); e /= (s.length - 4);
      if (best == null || e < best.mae()) best = new Cfg((int) k[0], k[1], k[2], e); }
    return best;
  }
  /** Next-week demand with a distribution-free interval from recent one-step errors (conformal-style). */
  static Pred predict(double[] s) {
    int n = s.length;
    if (n < 12) { double m = mean(s, Math.max(0, n - 4), n), d = sd(s, Math.max(0, n - 8), n); return new Pred(Math.max(0, m - 1.28 * d), m, m + 1.28 * d, "moving_average"); }
    Cfg c = best(s); double[] f = run(s, c.type(), c.a(), c.b());
    List<Double> e = new ArrayList<>(); for (int t = Math.max(4, n - 16); t < n; t++) e.add(s[t] - f[t]); Collections.sort(e);
    double m = Math.max(0, f[n]);
    String name = c.type() == 0 ? "moving_average" : c.type() == 1 ? String.format(L, "exp_smoothing(a=%.1f)", c.a()) : "damped_holt";
    return new Pred(Math.max(0, Math.min(m, m + q(e, .1))), m, Math.max(m, m + q(e, .9)), name + "+interval");
  }
  static List<Map<String, Object>> forecastAll(List<Sale> sales) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (String p : new TreeSet<>(sales.stream().map(Sale::product).toList())) {
      double[] s = weekly(sales, p); int n = s.length; if (n < 5) continue;
      Pred pr = predict(s); double w = (pr.hi() - pr.lo()) / Math.max(pr.m(), 1);
      String rel = w < .6 ? "high" : w < 1.2 ? "medium" : "low"; if (n < 12 && rel.equals("high")) rel = "medium";
      Double trend = null; if (n >= 8) { double prev = 0, last = 0; for (int i = n - 8; i < n - 4; i++) prev += s[i]; for (int i = n - 4; i < n; i++) last += s[i]; if (prev > 0) trend = r2((last - prev) / prev * 100); }
      Map<String, Object> m = new LinkedHashMap<>(); m.put("product", p); m.put("p10", (long) Math.round(pr.lo())); m.put("p50", (long) Math.round(pr.m())); m.put("p90", (long) Math.round(pr.hi()));
      m.put("method", pr.method()); m.put("reliability", rel); m.put("trend_4w_pct", trend); m.put("weeks_of_data", n); m.put("hist", Arrays.copyOfRange(s, Math.max(0, n - 12), n)); out.add(m);
    }
    return out;
  }
  static Map<String, Object> evaluate(List<Sale> sales) {
    double ae = 0, ab = 0, se = 0, sb = 0; int N = 0, cov = 0, prods = 0;
    for (String p : new TreeSet<>(sales.stream().map(Sale::product).toList())) {
      double[] s = weekly(sales, p); if (s.length < 20) continue; prods++;
      for (int t = s.length - 8; t < s.length; t++) { Pred pr = predict(Arrays.copyOf(s, t)); double base = mean(s, t - 4, t);
        ae += Math.abs(s[t] - pr.m()); se += Math.pow(s[t] - pr.m(), 2); ab += Math.abs(s[t] - base); sb += Math.pow(s[t] - base, 2); if (s[t] >= pr.lo() && s[t] <= pr.hi()) cov++; N++; }
    }
    Map<String, Object> o = new LinkedHashMap<>();
    if (N == 0) { o.put("message", "मूल्यांकन के लिए हर product का कम से कम 20 हफ़्ते का data चाहिए"); return o; }
    o.put("products_evaluated", prods); o.put("test_points", N);
    o.put("model", Map.of("MAE", r2(ae / N), "RMSE", r2(Math.sqrt(se / N)))); o.put("baseline_moving_avg4", Map.of("MAE", r2(ab / N), "RMSE", r2(Math.sqrt(sb / N))));
    o.put("mae_improvement_pct", r2((ab - ae) / ab * 100)); o.put("interval_coverage_target_0.80", r2(cov / (double) N)); return o;
  }

  static Map<String, Object> alert(String type, String sev, String product, String msg, String why, Map<String, Object> ev) {
    Map<String, Object> a = new LinkedHashMap<>(); a.put("type", type); a.put("severity", sev); a.put("product", product); a.put("message", msg); a.put("why", why); a.put("evidence", ev); return a;
  }
  static List<Map<String, Object>> alerts(List<Sale> sales, List<Purchase> pur) {
    List<Map<String, Object>> A = new ArrayList<>(); if (sales.isEmpty() || pur.isEmpty()) return A;
    LocalDate ref = Stream.concat(sales.stream().map(Sale::date), pur.stream().map(Purchase::date)).max(Comparator.naturalOrder()).get();
    List<Purchase> ps = pur.stream().sorted(Comparator.comparing(Purchase::date)).toList();
    for (var g : ps.stream().collect(Collectors.groupingBy(p -> p.product() + "|" + p.supplier(), LinkedHashMap::new, Collectors.toList())).values()) {
      if (g.size() < 4) continue; Purchase lp = g.get(g.size() - 1); double last = lp.cost();
      List<Double> prev = g.subList(Math.max(0, g.size() - 6), g.size() - 1).stream().map(Purchase::cost).toList(); double med = median(prev);
      double mad = median(prev.stream().map(x -> Math.abs(x - med)).toList()), pct = (last - med) / med * 100;
      if (pct >= 10 && last - med > 3 * Math.max(mad * 1.4826, 0.01 * med))
        A.add(alert("price_spike", pct >= 20 ? "high" : "medium", lp.product(), String.format(L, "%s से %s का रेट अचानक बढ़ा: ₹%.0f → ₹%.0f (+%.0f%%)", lp.supplier(), lp.product(), med, last, pct),
          "पिछली खरीदों के सामान्य रेट से इस बार का रेट काफ़ी ज़्यादा है।", Map.of("supplier", lp.supplier(), "usual", r2(med), "latest", r2(last), "date", lp.date().toString())));
    }
    Map<String, Double> cost = new HashMap<>(); for (Purchase p : ps) cost.put(p.product(), p.cost());
    Map<String, DoubleSummaryStatistics> rec = sales.stream().filter(s -> s.date().isAfter(ref.minusDays(30))).collect(Collectors.groupingBy(Sale::product, Collectors.summarizingDouble(Sale::price)));
    rec.forEach((p, st) -> { Double c = cost.get(p); if (c == null) return; double mg = (st.getAverage() - c) / st.getAverage() * 100;
      if (mg < 5) A.add(alert("low_margin", mg < 0 ? "high" : "medium", p, mg >= 0 ? String.format(L, "%s पर मुनाफ़ा बहुत कम है (%.1f%%)", p, mg) : String.format(L, "%s बेचने पर नुकसान हो रहा है (%.1f%%)", p, mg),
        "पिछले 30 दिन का औसत बिक्री भाव, ताज़ा खरीद भाव के बहुत करीब या उससे कम है।", Map.of("avg_sell_price", r2(st.getAverage()), "latest_cost", r2(c), "margin_pct", r2(mg)))); });
    Map<String, Double> bought = pur.stream().collect(Collectors.groupingBy(Purchase::product, Collectors.summingDouble(Purchase::qty)));
    Map<String, Double> sold = sales.stream().collect(Collectors.groupingBy(Sale::product, Collectors.summingDouble(Sale::qty)));
    Map<String, LocalDate> lastSale = new HashMap<>(); for (Sale s : sales) lastSale.merge(s.product(), s.date(), (x, y) -> x.isAfter(y) ? x : y);
    bought.forEach((p, b) -> { double stock = b - sold.getOrDefault(p, 0.0); long idle = lastSale.containsKey(p) ? ChronoUnit.DAYS.between(lastSale.get(p), ref) : 999;
      if (stock > 0 && idle >= 30) A.add(alert("dead_stock", "medium", p, String.format(L, "%s %d दिन से नहीं बिका; लगभग %.0f यूनिट (≈₹%,.0f) अटका है", p, idle, stock, stock * cost.get(p)),
        "खरीद के मुकाबले बिक्री बहुत कम/बंद है, इसलिए पैसा स्टॉक में फँसा है।", Map.of("idle_days", idle, "est_stock", Math.round(stock)))); });
    TreeMap<LocalDate, Double> w = new TreeMap<>(); for (Purchase p : pur) w.merge(wk(p.date()), p.qty() * p.cost(), Double::sum);
    if (w.size() >= 8) { double last = w.lastEntry().getValue(); List<Double> base = new ArrayList<>(w.values()); base.remove(base.size() - 1); double med = median(base), mad = median(base.stream().map(x -> Math.abs(x - med)).toList());
      if (last > 1.3 * med && last > med + 3 * 1.4826 * mad) A.add(alert("unusual_spend", "medium", "सभी", String.format(L, "इस हफ़्ते की खरीद का खर्च ₹%,.0f है, सामान्यतः ₹%,.0f", last, med), "साप्ताहिक खरीद खर्च सामान्य दायरे से बाहर है।", Map.of("usual", Math.round(med), "latest", Math.round(last)))); }
    A.sort(Comparator.comparing(a -> !a.get("severity").equals("high"))); return A;
  }

  static Map<String, Object> profitFacts(List<Sale> sales, List<Purchase> pur, List<Map<String, Object>> al) {
    Map<String, double[]> cm = new HashMap<>(), ov = new HashMap<>();
    for (Purchase p : pur) { for (double[] a : List.of(cm.computeIfAbsent(p.product() + "|" + YearMonth.from(p.date()), k -> new double[2]), ov.computeIfAbsent(p.product(), k -> new double[2]))) { a[0] += p.cost() * p.qty(); a[1] += p.qty(); } }
    TreeMap<YearMonth, Map<String, Double>> prof = new TreeMap<>(); LocalDate last = sales.get(0).date();
    for (Sale s : sales) { if (s.date().isAfter(last)) last = s.date(); YearMonth ym = YearMonth.from(s.date()); double[] a = cm.get(s.product() + "|" + ym); if (a == null) a = ov.get(s.product());
      double c = a == null ? s.price() : a[0] / a[1]; prof.computeIfAbsent(ym, k -> new HashMap<>()).merge(s.product(), s.qty() * (s.price() - c), Double::sum); }
    List<YearMonth> ms = new ArrayList<>(prof.keySet()); if (last.getDayOfMonth() < last.lengthOfMonth()) ms.remove(ms.size() - 1); if (ms.size() < 2) return null;
    YearMonth pm = ms.get(ms.size() - 2), cmn = ms.get(ms.size() - 1); Map<String, Double> P = prof.get(pm), C = prof.get(cmn);
    Map<String, Double> delta = new HashMap<>(); Set<String> keys = new TreeSet<>(P.keySet()); keys.addAll(C.keySet()); for (String k : keys) delta.put(k, C.getOrDefault(k, 0.0) - P.getOrDefault(k, 0.0));
    List<Map.Entry<String, Double>> dr = delta.entrySet().stream().filter(e -> e.getValue() < 0).sorted(Map.Entry.comparingByValue()).limit(3).toList();
    Set<String> names = dr.stream().map(Map.Entry::getKey).collect(Collectors.toSet());
    Map<String, Object> f = new LinkedHashMap<>(); f.put("prev_month", pm.toString()); f.put("cur_month", cmn.toString());
    f.put("prev", Math.round(P.values().stream().mapToDouble(x -> x).sum())); f.put("cur", Math.round(C.values().stream().mapToDouble(x -> x).sum()));
    f.put("drivers", dr.stream().map(e -> Map.of("product", e.getKey(), "change", Math.round(e.getValue()))).toList());
    f.put("reasons", al.stream().filter(a -> names.contains(a.get("product"))).map(a -> (String) a.get("message")).limit(3).toList()); return f;
  }
  static boolean has(String q, String... k) { for (String s : k) if (q.contains(s)) return true; return false; }
  static String msgs(List<Map<String, Object>> a, String none) { return a.isEmpty() ? none : a.stream().map(x -> x.get("message") + "।").collect(Collectors.joining(" ")); }
  @SuppressWarnings("unchecked")
  static Map<String, Object> ask(String qs, List<Sale> sales, List<Purchase> pur) {
    Map<String, Object> out = new LinkedHashMap<>(); if (sales.isEmpty()) { out.put("answer", "पहले डेटा अपलोड करें।"); return out; }
    String q = qs.toLowerCase(); var al = alerts(sales, pur); String txt; Object facts;
    if (has(q, "profit", "मुनाफ", "फायदा", "फ़ायदा", "कमाई")) {
      Map<String, Object> f = pur.isEmpty() ? null : profitFacts(sales, pur, al); facts = f;
      if (f == null) txt = "मुनाफ़े की तुलना के लिए purchases data और कम से कम 2 पूरे महीने का data चाहिए।";
      else { long cur = (Long) f.get("cur"), prev = (Long) f.get("prev"); double chg = (cur - prev) / Math.max(Math.abs(prev), 1.0) * 100;
        txt = String.format(L, "%s का अनुमानित मुनाफ़ा ₹%,d रहा, %s में ₹%,d था (%+.0f%%).", f.get("cur_month"), cur, f.get("prev_month"), prev, chg);
        var dr = (List<Map<String, Object>>) f.get("drivers"); if (!dr.isEmpty()) txt += " सबसे ज़्यादा गिरावट: " + dr.stream().map(d -> d.get("product") + String.format(L, " (₹%,d)", (Long) d.get("change"))).collect(Collectors.joining(", ")) + ".";
        var rs = (List<String>) f.get("reasons"); if (!rs.isEmpty()) txt += " संभावित कारण: " + String.join("; ", rs) + ".";
        txt += " (मुनाफ़ा = बिक्री − अनुमानित खरीद लागत; किराया आदि शामिल नहीं।)"; }
    } else if (has(q, "बेकार", "dead", "पड़ा", "अटका")) { var a = al.stream().filter(x -> x.get("type").equals("dead_stock")).toList(); facts = a; txt = msgs(a, "अभी कोई dead stock नहीं मिला।"); }
    else if (has(q, "rate", "रेट", "supplier", "सप्लायर")) { var a = al.stream().filter(x -> x.get("type").equals("price_spike")).toList(); facts = a; txt = msgs(a, "किसी सप्लायर का रेट असामान्य नहीं बढ़ा।"); }
    else if (has(q, "demand", "बिक", "ज्यादा", "ज़्यादा", "अगले")) {
      var top = forecastAll(sales).stream().filter(f -> f.get("trend_4w_pct") != null).sorted(Comparator.comparingDouble(f -> -(Double) f.get("trend_4w_pct"))).limit(3).toList(); facts = top;
      txt = top.stream().map(f -> String.format(L, "%s: अगले हफ़्ते %d–%d यूनिट (अनुमान %d), भरोसा: %s, पिछले 4 हफ़्ते %+.0f%%।", f.get("product"), f.get("p10"), f.get("p90"), f.get("p50"), f.get("reliability"), f.get("trend_4w_pct"))).collect(Collectors.joining(" ")); }
    else { var a = al.stream().limit(5).toList(); facts = a; txt = msgs(a, "अभी कोई बड़ी चेतावनी नहीं है।"); }
    String key = System.getenv("ANTHROPIC_API_KEY");
    if (key != null && !key.isBlank()) try {
      String body = Json.of(Map.of("model", System.getenv().getOrDefault("VYAPARIQ_MODEL", "claude-sonnet-5-5"), "max_tokens", 400,
        "system", "तुम एक छोटे दुकानदार के सहायक हो। सिर्फ दिए गए तथ्यों के आधार पर आसान हिंदी में 3-4 वाक्यों में जवाब दो। तथ्यों में न हो तो अंदाज़ा मत लगाओ।",
        "messages", List.of(Map.of("role", "user", "content", "सवाल: " + qs + "\nतथ्य: " + Json.of(facts) + "\nड्राफ़्ट जवाब: " + txt))));
      HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("https://api.anthropic.com/v1/messages")).header("x-api-key", key).header("anthropic-version", "2023-06-01")
        .header("content-type", "application/json").timeout(java.time.Duration.ofSeconds(30)).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
      txt = Json.field(r.body(), "text");
    } catch (Exception e) { /* LLM न चले तो template जवाब */ }
    out.put("answer", txt); out.put("facts", facts); return out;
  }

  static List<Map<String, Object>> forecastWithStock(List<Sale> sales, List<Purchase> pur, Map<String, Double> manual) {
    Map<String, Double> bought = pur.stream().collect(Collectors.groupingBy(Purchase::product, Collectors.summingDouble(Purchase::qty)));
    Map<String, Double> sold = sales.stream().collect(Collectors.groupingBy(Sale::product, Collectors.summingDouble(Sale::qty)));
    var f = forecastAll(sales);
    for (var m : f) { String p = (String) m.get("product"); boolean man = manual.containsKey(p);
      double stock = Math.max(0, man ? manual.get(p) : bought.getOrDefault(p, 0.0) - sold.getOrDefault(p, 0.0)); long p50 = (Long) m.get("p50"), p90 = (Long) m.get("p90"); String tip;
      if (p50 <= 0) tip = "मांग बहुत कम है, order की ज़रूरत नहीं"; else if (stock < p50) tip = String.format(L, "अभी order करें: लगभग %d यूनिट", Math.max(1, Math.round(p90 - stock)));
      else if (stock < p90) tip = "स्टॉक कम पड़ सकता है, जल्द review करें"; else if (stock > 4.0 * p50) tip = "स्टॉक ज़्यादा है, नया order रोकें"; else tip = "स्टॉक ठीक है";
      m.put("stock", Math.round(stock)); m.put("stock_source", man ? "manual" : "estimated"); m.put("weeks_cover", p50 > 0 ? r2(stock / p50) : null); m.put("suggestion", tip); }
    return f;
  }
  static Map<String, Object> dashboard(List<Sale> sales, List<Purchase> pur, int alertCount) {
    Map<String, Object> o = new LinkedHashMap<>(); if (sales.isEmpty()) { o.put("empty", true); return o; }
    LocalDate ref = sales.stream().map(Sale::date).max(Comparator.naturalOrder()).get(); Map<String, double[]> ov = new HashMap<>();
    for (Purchase p : pur) { double[] a = ov.computeIfAbsent(p.product(), k -> new double[2]); a[0] += p.cost() * p.qty(); a[1] += p.qty(); }
    double rev = 0, prevRev = 0, profit = 0; Map<String, Double> pp = new HashMap<>(); TreeMap<LocalDate, Double> daily = new TreeMap<>(); for (int i = 29; i >= 0; i--) daily.put(ref.minusDays(i), 0.0);
    for (Sale s : sales) { long age = ChronoUnit.DAYS.between(s.date(), ref); double v = s.qty() * s.price();
      if (age < 30) { rev += v; daily.merge(s.date(), v, Double::sum); double[] a = ov.get(s.product()); double c = a == null ? s.price() : a[0] / a[1]; double pf = s.qty() * (s.price() - c); profit += pf; pp.merge(s.product(), pf, Double::sum); } else if (age < 60) prevRev += v; }
    o.put("ref_date", ref.toString()); o.put("revenue_30d", Math.round(rev)); o.put("revenue_change_pct", prevRev > 0 ? r2((rev - prevRev) / prevRev * 100) : null); o.put("profit_30d_est", Math.round(profit));
    o.put("alerts", alertCount); o.put("products", sales.stream().map(Sale::product).distinct().count());
    o.put("daily", daily.entrySet().stream().map(e -> Map.of("d", e.getKey().toString(), "v", Math.round(e.getValue()))).toList());
    o.put("top_profit", pp.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue().reversed()).limit(5).map(e -> Map.of("product", e.getKey(), "profit", Math.round(e.getValue()))).toList()); return o;
  }
}
