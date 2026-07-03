package server;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class MdmMcpServer {
  private static final int DEFAULT_PORT = 8080;
  private static final List<String> REQUIRED_COLUMNS = listOf("id", "name", "email", "phone", "source");

  private final Map<String, List<Record>> jobs = new HashMap<String, List<Record>>();
  private final Map<String, Map<String, Object>> lineageByJob = new HashMap<String, Map<String, Object>>();
  private final Map<String, List<Map<String, Object>>> clustersByJob = new HashMap<String, List<Map<String, Object>>>();
  private final Map<String, ValidationResult> validationsByJob = new HashMap<String, ValidationResult>();

  public static void main(String[] args) throws IOException {
    int port = readPort(args);
    final MdmMcpServer engine = new MdmMcpServer();
    HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);

    server.createContext("/health", new JsonHandler() {
      @Override
      protected Object handleJson(HttpExchange exchange, Map<String, Object> request) {
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("ok", true);
        response.put("service", "k-yashwanth-mdm-core");
        response.put("tools", listOf(
            "ingest_payload",
            "execute_reconciliation",
            "fetch_audit_lineage",
            "fetch_duplicate_clusters"));
        return response;
      }
    });

    server.createContext("/mcp/tools/ingest_payload", new JsonHandler() {
      @Override
      protected Object handleJson(HttpExchange exchange, Map<String, Object> request) {
        String payload = stringValue(request.get("payload"));
        return engine.ingestPayload(payload);
      }
    });

    server.createContext("/mcp/tools/execute_reconciliation", new JsonHandler() {
      @Override
      protected Object handleJson(HttpExchange exchange, Map<String, Object> request) {
        String jobId = stringValue(request.get("jobId"));
        return engine.executeReconciliation(jobId);
      }
    });

    server.createContext("/mcp/tools/fetch_audit_lineage", new JsonHandler() {
      @Override
      protected Object handleJson(HttpExchange exchange, Map<String, Object> request) {
        String jobId = stringValue(request.get("jobId"));
        return engine.fetchAuditLineage(jobId);
      }
    });

    server.createContext("/mcp/tools/fetch_duplicate_clusters", new JsonHandler() {
      @Override
      protected Object handleJson(HttpExchange exchange, Map<String, Object> request) {
        String jobId = stringValue(request.get("jobId"));
        return engine.fetchDuplicateClusters(jobId);
      }
    });

    server.setExecutor(null);
    server.start();
    System.out.println("k-yashwanth-mdm-core listening on http://localhost:" + port);
  }

  public Map<String, Object> ingestPayload(String payload) {
    ValidationResult parsed = parseCsv(payload);
    String jobId = "job_" + UUID.randomUUID().toString().replace("-", "");
    jobs.put(jobId, parsed.records);
    validationsByJob.put(jobId, parsed);

    Map<String, Object> response = new LinkedHashMap<String, Object>();
    response.put("jobId", jobId);
    response.put("recordCount", parsed.records.size());
    response.put("warnings", parsed.warnings);
    return response;
  }

  public List<Map<String, Object>> executeReconciliation(String jobId) {
    List<Record> records = jobs.get(jobId);
    if (records == null) {
      return Collections.emptyList();
    }

    Map<String, List<Record>> buckets = new LinkedHashMap<String, List<Record>>();
    for (Record record : records) {
      String key = matchKey(record);
      if (!buckets.containsKey(key)) {
        buckets.put(key, new ArrayList<Record>());
      }
      buckets.get(key).add(record);
    }

    List<Map<String, Object>> goldenRecords = new ArrayList<Map<String, Object>>();
    Map<String, Object> lineage = new LinkedHashMap<String, Object>();
    List<Map<String, Object>> duplicateClusters = new ArrayList<Map<String, Object>>();

    for (Map.Entry<String, List<Record>> entry : buckets.entrySet()) {
      List<Record> bucket = entry.getValue();
      Record survivor = chooseSurvivor(bucket);
      List<String> collapsed = new ArrayList<String>();
      List<String> memberIds = new ArrayList<String>();
      Set<String> sources = new LinkedHashSet<String>();
      double confidence = confidenceFor(entry.getKey(), bucket);
      boolean reviewRequired = bucket.size() > 1 && confidence < 0.90;

      for (Record record : bucket) {
        memberIds.add(record.id);
        if (!record.id.equals(survivor.id)) {
          collapsed.add(record.id);
        }
        if (record.source.length() > 0) {
          sources.add(record.source);
        }
      }

      Map<String, Object> golden = new LinkedHashMap<String, Object>();
      golden.put("survivorId", survivor.id);
      golden.put("goldenName", bestValue(bucket, "name"));
      golden.put("email", bestValue(bucket, "email"));
      golden.put("phone", bestValue(bucket, "phone"));
      golden.put("sourceAuthority", survivor.source);
      golden.put("deprecatedIds", collapsed);
      golden.put("matchKey", entry.getKey());
      golden.put("completenessScore", completenessScore(survivor));
      golden.put("confidence", confidence);
      golden.put("reviewRequired", reviewRequired);
      goldenRecords.add(golden);

      Map<String, Object> audit = new LinkedHashMap<String, Object>();
      audit.put("survivorId", survivor.id);
      audit.put("survivorName", bestValue(bucket, "name"));
      audit.put("collapsedIds", collapsed);
      audit.put("contributingSources", new ArrayList<String>(sources));
      audit.put("matchKey", entry.getKey());
      audit.put("confidence", confidence);
      audit.put("completenessScore", completenessScore(survivor));
      audit.put("reviewRequired", reviewRequired);
      audit.put("reason", reasonFor(entry.getKey(), collapsed));
      audit.put("executedAt", Instant.now().toString());
      lineage.put(survivor.id, audit);

      if (bucket.size() > 1) {
        Map<String, Object> cluster = new LinkedHashMap<String, Object>();
        cluster.put("matchKey", entry.getKey());
        cluster.put("memberIds", memberIds);
        cluster.put("survivorId", survivor.id);
        cluster.put("mergedIds", collapsed);
        cluster.put("sources", new ArrayList<String>(sources));
        cluster.put("confidence", confidence);
        cluster.put("reviewRequired", reviewRequired);
        cluster.put("reason", reasonFor(entry.getKey(), collapsed));
        duplicateClusters.add(cluster);
      }
    }

    Collections.sort(goldenRecords, new Comparator<Map<String, Object>>() {
      @Override
      public int compare(Map<String, Object> left, Map<String, Object> right) {
        Double leftConfidence = (Double) left.get("confidence");
        Double rightConfidence = (Double) right.get("confidence");
        return rightConfidence.compareTo(leftConfidence);
      }
    });

    lineageByJob.put(jobId, lineage);
    clustersByJob.put(jobId, duplicateClusters);
    return goldenRecords;
  }

  public Map<String, Object> fetchAuditLineage(String jobId) {
    Map<String, Object> lineage = lineageByJob.get(jobId);
    if (lineage == null) {
      return Collections.emptyMap();
    }
    return lineage;
  }

  public List<Map<String, Object>> fetchDuplicateClusters(String jobId) {
    List<Map<String, Object>> clusters = clustersByJob.get(jobId);
    if (clusters == null) {
      return Collections.emptyList();
    }
    return clusters;
  }

  private ValidationResult parseCsv(String payload) {
    List<Record> records = new ArrayList<Record>();
    List<String> warnings = new ArrayList<String>();
    List<String> lines = nonEmptyLines(payload);

    if (lines.isEmpty()) {
      warnings.add("CSV payload is empty.");
      return new ValidationResult(records, warnings);
    }

    List<String> headerCells = splitCsvLine(lines.get(0));
    List<String> headers = normalizeHeaders(headerCells);
    boolean hasHeader = containsAnyRequiredHeader(headers);
    if (!hasHeader) {
      headers = listOf("id", "name", "email", "phone", "source", "updated_at");
    } else {
      for (String requiredColumn : REQUIRED_COLUMNS) {
        if (!headers.contains(requiredColumn)) {
          warnings.add("Missing required column: " + requiredColumn + ".");
        }
      }
    }

    int startIndex = hasHeader ? 1 : 0;
    for (int index = startIndex; index < lines.size(); index++) {
      List<String> values = splitCsvLine(lines.get(index));
      if (values.isEmpty() || allBlank(values)) {
        continue;
      }

      Map<String, String> row = new HashMap<String, String>();
      for (int column = 0; column < headers.size(); column++) {
        row.put(headers.get(column), column < values.size() ? values.get(column).trim() : "");
      }

      String id = valueOrDefault(row.get("id"), "ROW-" + leftPad(records.size() + 1, 3));
      String name = valueOrDefault(row.get("name"), "Unknown Entity");
      String email = valueOrDefault(row.get("email"), "");
      String phone = valueOrDefault(row.get("phone"), "");
      String source = valueOrDefault(row.get("source"), "Unlabeled_Source");
      String updatedAt = valueOrDefault(row.get("updated_at"), "");

      if (email.length() > 0 && !email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
        warnings.add("Row " + (index + 1) + " has a malformed email: " + email + ".");
      }
      if (phone.length() > 0 && phone.replaceAll("\\D", "").length() < 7) {
        warnings.add("Row " + (index + 1) + " has a short or malformed phone: " + phone + ".");
      }

      records.add(new Record(id, name, email, phone, source, updatedAt));
    }

    if (records.isEmpty()) {
      warnings.add("No usable data rows were found.");
    }
    return new ValidationResult(records, warnings);
  }

  private String matchKey(Record record) {
    String emailStem = record.email.split("@")[0].replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    String phoneStem = record.phone.replaceAll("\\D", "");
    if (phoneStem.length() > 7) {
      phoneStem = phoneStem.substring(phoneStem.length() - 7);
    }
    String nameStem = record.name.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    if (phoneStem.length() > 0) {
      return "phone:" + phoneStem;
    }
    if (emailStem.length() > 0) {
      return emailStem;
    }
    return "name:" + nameStem;
  }

  private Record chooseSurvivor(List<Record> bucket) {
    Record best = bucket.get(0);
    for (Record record : bucket) {
      if (survivorScore(record) > survivorScore(best)) {
        best = record;
      }
    }
    return best;
  }

  private String bestValue(List<Record> bucket, String field) {
    Record survivor = chooseSurvivor(bucket);
    String survivorValue = survivor.value(field);
    if (survivorValue.length() > 0) {
      return survivorValue;
    }
    for (Record record : bucket) {
      String value = record.value(field);
      if (value.length() > 0) {
        return value;
      }
    }
    return "";
  }

  private int survivorScore(Record record) {
    return completenessScore(record) * 10 + sourceRank(record.source);
  }

  private int completenessScore(Record record) {
    int score = 0;
    if (record.id.length() > 0) score += 1;
    if (record.name.length() > 0 && !"Unknown Entity".equals(record.name)) score += 2;
    if (record.email.length() > 0) score += 3;
    if (record.phone.replaceAll("\\D", "").length() >= 7) score += 3;
    if (record.source.length() > 0 && !"Unlabeled_Source".equals(record.source)) score += 1;
    if (record.updatedAt.length() > 0) score += 1;
    return score;
  }

  private int sourceRank(String source) {
    if ("Salesforce".equals(source)) return 5;
    if ("SAP".equals(source)) return 4;
    if ("HubSpot".equals(source)) return 3;
    if ("SupportDesk".equals(source)) return 2;
    if ("Web_Form".equals(source)) return 2;
    if ("Legacy_DB".equals(source)) return 1;
    return 0;
  }

  private double confidenceFor(String matchKey, List<Record> bucket) {
    if (bucket.size() <= 1) {
      return 0.73;
    }
    double base;
    if (matchKey.startsWith("phone:")) {
      base = 0.91;
    } else if (matchKey.startsWith("name:")) {
      base = 0.70;
    } else {
      base = 0.86;
    }
    double confidence = base + Math.min(bucket.size(), 4) * 0.02;
    return Math.min(0.99, Math.round(confidence * 100.0) / 100.0);
  }

  private String reasonFor(String matchKey, List<String> collapsed) {
    if (collapsed.isEmpty()) {
      return "No duplicate matched this record.";
    }
    if (matchKey.startsWith("phone:")) {
      return "Same phone ending in " + matchKey.substring("phone:".length()) + ".";
    }
    if (matchKey.startsWith("name:")) {
      return "Same normalized name.";
    }
    return "Same email identity.";
  }

  private static int readPort(String[] args) {
    if (args != null && args.length > 0) {
      try {
        return Integer.parseInt(args[0]);
      } catch (NumberFormatException ignored) {
        return DEFAULT_PORT;
      }
    }
    String envPort = System.getenv("PORT");
    if (envPort != null && envPort.length() > 0) {
      try {
        return Integer.parseInt(envPort);
      } catch (NumberFormatException ignored) {
        return DEFAULT_PORT;
      }
    }
    return DEFAULT_PORT;
  }

  private static List<String> nonEmptyLines(String payload) {
    List<String> lines = new ArrayList<String>();
    if (payload == null) {
      return lines;
    }
    BufferedReader reader = new BufferedReader(new InputStreamReader(
        new java.io.ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)),
        StandardCharsets.UTF_8));
    String line;
    try {
      while ((line = reader.readLine()) != null) {
        if (line.trim().length() > 0) {
          lines.add(line);
        }
      }
    } catch (IOException ignored) {
      return lines;
    }
    return lines;
  }

  private static List<String> splitCsvLine(String line) {
    List<String> cells = new ArrayList<String>();
    StringBuilder current = new StringBuilder();
    boolean quoted = false;

    for (int index = 0; index < line.length(); index++) {
      char currentChar = line.charAt(index);
      if (currentChar == '"') {
        boolean escapedQuote = quoted && index + 1 < line.length() && line.charAt(index + 1) == '"';
        if (escapedQuote) {
          current.append('"');
          index++;
        } else {
          quoted = !quoted;
        }
      } else if (currentChar == ',' && !quoted) {
        cells.add(current.toString().trim());
        current.setLength(0);
      } else {
        current.append(currentChar);
      }
    }
    cells.add(current.toString().trim());
    return cells;
  }

  private static List<String> normalizeHeaders(List<String> headerCells) {
    List<String> headers = new ArrayList<String>();
    for (String header : headerCells) {
      String normalized = header.toLowerCase(Locale.ROOT)
          .trim()
          .replaceAll("[^a-z0-9]+", "_")
          .replaceAll("^_|_$", "");
      headers.add(normalized);
    }
    return headers;
  }

  private static boolean containsAnyRequiredHeader(List<String> headers) {
    for (String requiredColumn : REQUIRED_COLUMNS) {
      if (headers.contains(requiredColumn)) {
        return true;
      }
    }
    return false;
  }

  private static boolean allBlank(List<String> values) {
    for (String value : values) {
      if (value != null && value.trim().length() > 0) {
        return false;
      }
    }
    return true;
  }

  private static String leftPad(int number, int width) {
    String value = String.valueOf(number);
    while (value.length() < width) {
      value = "0" + value;
    }
    return value;
  }

  private static String valueOrDefault(String value, String fallback) {
    return value == null || value.trim().length() == 0 ? fallback : value.trim();
  }

  private static String stringValue(Object value) {
    return value == null ? "" : String.valueOf(value);
  }

  private static List<String> listOf(String... values) {
    List<String> list = new ArrayList<String>();
    Collections.addAll(list, values);
    return list;
  }

  private abstract static class JsonHandler implements HttpHandler {
    @Override
    public final void handle(HttpExchange exchange) throws IOException {
      addCorsHeaders(exchange.getResponseHeaders());
      if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
        exchange.sendResponseHeaders(204, -1);
        return;
      }
      if (!"POST".equalsIgnoreCase(exchange.getRequestMethod()) && !"/health".equals(exchange.getRequestURI().getPath())) {
        writeJson(exchange, 405, error("Only POST is supported for MCP tool routes."));
        return;
      }

      try {
        String body = readBody(exchange.getRequestBody());
        Map<String, Object> request = body.trim().length() == 0
            ? Collections.<String, Object>emptyMap()
            : Json.parseObject(body);
        writeJson(exchange, 200, handleJson(exchange, request));
      } catch (IllegalArgumentException ex) {
        writeJson(exchange, 400, error(ex.getMessage()));
      } catch (Exception ex) {
        writeJson(exchange, 500, error("Server error: " + ex.getMessage()));
      }
    }

    protected abstract Object handleJson(HttpExchange exchange, Map<String, Object> request);

    private static Map<String, Object> error(String message) {
      Map<String, Object> error = new LinkedHashMap<String, Object>();
      error.put("error", message);
      return error;
    }

    private static void addCorsHeaders(Headers headers) {
      headers.set("Access-Control-Allow-Origin", "*");
      headers.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
      headers.set("Access-Control-Allow-Headers", "Content-Type");
    }

    private static String readBody(InputStream inputStream) throws IOException {
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      byte[] buffer = new byte[4096];
      int read;
      while ((read = inputStream.read(buffer)) != -1) {
        output.write(buffer, 0, read);
      }
      return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeJson(HttpExchange exchange, int status, Object value) throws IOException {
      byte[] bytes = Json.stringify(value).getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
      exchange.sendResponseHeaders(status, bytes.length);
      OutputStream response = exchange.getResponseBody();
      response.write(bytes);
      response.close();
    }
  }

  private static final class ValidationResult {
    private final List<Record> records;
    private final List<String> warnings;

    private ValidationResult(List<Record> records, List<String> warnings) {
      this.records = records;
      this.warnings = warnings;
    }
  }

  private static final class Record {
    private final String id;
    private final String name;
    private final String email;
    private final String phone;
    private final String source;
    private final String updatedAt;

    private Record(String id, String name, String email, String phone, String source, String updatedAt) {
      this.id = id;
      this.name = name;
      this.email = email;
      this.phone = phone;
      this.source = source;
      this.updatedAt = updatedAt;
    }

    private String value(String field) {
      if ("id".equals(field)) return id;
      if ("name".equals(field)) return name;
      if ("email".equals(field)) return email;
      if ("phone".equals(field)) return phone;
      if ("source".equals(field)) return source;
      if ("updated_at".equals(field)) return updatedAt;
      return "";
    }
  }

  private static final class Json {
    private final String text;
    private int position;

    private Json(String text) {
      this.text = text;
    }

    private static Map<String, Object> parseObject(String text) {
      Json parser = new Json(text);
      Object value = parser.parseValue();
      parser.skipWhitespace();
      if (parser.position != parser.text.length()) {
        throw new IllegalArgumentException("Invalid JSON request.");
      }
      if (!(value instanceof Map)) {
        throw new IllegalArgumentException("JSON request must be an object.");
      }
      return (Map<String, Object>) value;
    }

    private static String stringify(Object value) {
      if (value == null) return "null";
      if (value instanceof String) return quote((String) value);
      if (value instanceof Number || value instanceof Boolean) return String.valueOf(value);
      if (value instanceof Map) {
        StringBuilder json = new StringBuilder("{");
        boolean first = true;
        for (Object entryObject : ((Map<?, ?>) value).entrySet()) {
          Map.Entry<?, ?> entry = (Map.Entry<?, ?>) entryObject;
          if (!first) json.append(",");
          json.append(quote(String.valueOf(entry.getKey()))).append(":").append(stringify(entry.getValue()));
          first = false;
        }
        return json.append("}").toString();
      }
      if (value instanceof Iterable) {
        StringBuilder json = new StringBuilder("[");
        boolean first = true;
        for (Object item : (Iterable<?>) value) {
          if (!first) json.append(",");
          json.append(stringify(item));
          first = false;
        }
        return json.append("]").toString();
      }
      return quote(String.valueOf(value));
    }

    private Object parseValue() {
      skipWhitespace();
      if (position >= text.length()) {
        throw new IllegalArgumentException("Invalid JSON request.");
      }
      char current = text.charAt(position);
      if (current == '{') return parseMap();
      if (current == '[') return parseArray();
      if (current == '"') return parseString();
      if (current == 't' && text.startsWith("true", position)) {
        position += 4;
        return Boolean.TRUE;
      }
      if (current == 'f' && text.startsWith("false", position)) {
        position += 5;
        return Boolean.FALSE;
      }
      if (current == 'n' && text.startsWith("null", position)) {
        position += 4;
        return null;
      }
      return parseNumber();
    }

    private Map<String, Object> parseMap() {
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      expect('{');
      skipWhitespace();
      if (peek('}')) {
        position++;
        return map;
      }
      while (true) {
        String key = parseString();
        skipWhitespace();
        expect(':');
        map.put(key, parseValue());
        skipWhitespace();
        if (peek('}')) {
          position++;
          return map;
        }
        expect(',');
      }
    }

    private List<Object> parseArray() {
      List<Object> list = new ArrayList<Object>();
      expect('[');
      skipWhitespace();
      if (peek(']')) {
        position++;
        return list;
      }
      while (true) {
        list.add(parseValue());
        skipWhitespace();
        if (peek(']')) {
          position++;
          return list;
        }
        expect(',');
      }
    }

    private String parseString() {
      expect('"');
      StringBuilder result = new StringBuilder();
      while (position < text.length()) {
        char current = text.charAt(position++);
        if (current == '"') {
          return result.toString();
        }
        if (current == '\\') {
          if (position >= text.length()) {
            throw new IllegalArgumentException("Invalid JSON escape.");
          }
          char escaped = text.charAt(position++);
          if (escaped == '"' || escaped == '\\' || escaped == '/') result.append(escaped);
          else if (escaped == 'b') result.append('\b');
          else if (escaped == 'f') result.append('\f');
          else if (escaped == 'n') result.append('\n');
          else if (escaped == 'r') result.append('\r');
          else if (escaped == 't') result.append('\t');
          else if (escaped == 'u') {
            String hex = text.substring(position, position + 4);
            result.append((char) Integer.parseInt(hex, 16));
            position += 4;
          } else {
            throw new IllegalArgumentException("Invalid JSON escape.");
          }
        } else {
          result.append(current);
        }
      }
      throw new IllegalArgumentException("Unterminated JSON string.");
    }

    private Number parseNumber() {
      int start = position;
      while (position < text.length() && "-+0123456789.eE".indexOf(text.charAt(position)) >= 0) {
        position++;
      }
      String value = text.substring(start, position);
      if (value.length() == 0) {
        throw new IllegalArgumentException("Invalid JSON value.");
      }
      if (value.indexOf('.') >= 0 || value.indexOf('e') >= 0 || value.indexOf('E') >= 0) {
        return Double.valueOf(value);
      }
      return Long.valueOf(value);
    }

    private void skipWhitespace() {
      while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
        position++;
      }
    }

    private void expect(char expected) {
      skipWhitespace();
      if (position >= text.length() || text.charAt(position) != expected) {
        throw new IllegalArgumentException("Invalid JSON request.");
      }
      position++;
    }

    private boolean peek(char expected) {
      skipWhitespace();
      return position < text.length() && text.charAt(position) == expected;
    }

    private static String quote(String value) {
      StringBuilder quoted = new StringBuilder("\"");
      for (int index = 0; index < value.length(); index++) {
        char current = value.charAt(index);
        if (current == '"') quoted.append("\\\"");
        else if (current == '\\') quoted.append("\\\\");
        else if (current == '\b') quoted.append("\\b");
        else if (current == '\f') quoted.append("\\f");
        else if (current == '\n') quoted.append("\\n");
        else if (current == '\r') quoted.append("\\r");
        else if (current == '\t') quoted.append("\\t");
        else if (current < 0x20) quoted.append(String.format("\\u%04x", (int) current));
        else quoted.append(current);
      }
      return quoted.append("\"").toString();
    }
  }
}
