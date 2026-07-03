package server;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class MdmMcpServer {
  private final Map<String, List<Record>> jobs = new HashMap<>();
  private final Map<String, Map<String, Object>> lineageByJob = new HashMap<>();

  public Map<String, String> ingestPayload(String payload) {
    String jobId = "job_" + UUID.randomUUID();
    jobs.put(jobId, parseCsv(payload));
    return Map.of("jobId", jobId);
  }

  public List<Map<String, Object>> executeReconciliation(String jobId) {
    List<Record> records = jobs.getOrDefault(jobId, List.of());
    Map<String, List<Record>> buckets = new LinkedHashMap<>();

    for (Record record : records) {
      buckets.computeIfAbsent(matchKey(record), ignored -> new ArrayList<>()).add(record);
    }

    List<Map<String, Object>> goldenRecords = new ArrayList<>();
    Map<String, Object> lineage = new LinkedHashMap<>();

    for (List<Record> bucket : buckets.values()) {
      Record survivor = bucket.stream().max(Comparator.comparingInt(this::score)).orElseThrow();
      List<String> collapsed = bucket.stream()
          .map(record -> record.id)
          .filter(id -> !id.equals(survivor.id))
          .toList();

      goldenRecords.add(Map.of(
          "survivorId", survivor.id,
          "goldenName", survivor.name,
          "email", survivor.email,
          "phone", survivor.phone,
          "sourceAuthority", survivor.source,
          "deprecatedIds", collapsed,
          "confidence", bucket.size() > 1 ? 0.92 : 0.73));

      lineage.put(survivor.id, Map.of(
          "survivorId", survivor.id,
          "collapsedIds", collapsed,
          "matchKey", matchKey(survivor),
          "executedAt", Instant.now().toString()));
    }

    lineageByJob.put(jobId, lineage);
    return goldenRecords;
  }

  public Map<String, Object> fetchAuditLineage(String jobId) {
    return lineageByJob.getOrDefault(jobId, Map.of());
  }

  private List<Record> parseCsv(String payload) {
    String[] lines = payload == null ? new String[0] : payload.split("\\R");
    List<Record> records = new ArrayList<>();

    for (int index = 1; index < lines.length; index++) {
      String[] cells = lines[index].split(",", -1);
      if (cells.length < 5) continue;
      records.add(new Record(
          cells[0].trim(),
          cells[1].trim(),
          cells[2].trim(),
          cells[3].trim(),
          cells[4].trim()));
    }

    return records;
  }

  private String matchKey(Record record) {
    String emailStem = record.email.split("@")[0].replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    String phoneStem = record.phone.replaceAll("\\D", "");
    if (phoneStem.length() > 7) {
      phoneStem = phoneStem.substring(phoneStem.length() - 7);
    }
    String nameStem = record.name.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    return !phoneStem.isBlank() ? "phone:" + phoneStem : !emailStem.isBlank() ? emailStem : "name:" + nameStem;
  }

  private int score(Record record) {
    return sourceRank(record.source) * 10 + record.email.length() + record.phone.replaceAll("\\D", "").length();
  }

  private int sourceRank(String source) {
    return switch (source) {
      case "Salesforce" -> 4;
      case "SAP" -> 3;
      case "HubSpot" -> 2;
      case "Legacy_DB" -> 1;
      default -> 0;
    };
  }

  private record Record(String id, String name, String email, String phone, String source) {}
}
