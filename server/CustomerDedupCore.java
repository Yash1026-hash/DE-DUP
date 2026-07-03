package server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class CustomerDedupCore {
  private static final double REVIEW_THRESHOLD = 0.90;

  public Result reconcile(List<CustomerRecord> input) {
    Map<String, List<CustomerRecord>> groupedByMatchKey = groupByMatchKey(input);
    List<CustomerRecord> deduplicatedRecords = new ArrayList<CustomerRecord>();
    List<DuplicateCluster> duplicateClusters = new ArrayList<DuplicateCluster>();

    for (Map.Entry<String, List<CustomerRecord>> entry : groupedByMatchKey.entrySet()) {
      String matchKey = entry.getKey();
      List<CustomerRecord> clusterMembers = entry.getValue();
      CustomerRecord survivor = selectSurvivor(clusterMembers);
      deduplicatedRecords.add(survivor);

      if (clusterMembers.size() > 1) {
        duplicateClusters.add(toDuplicateCluster(matchKey, survivor, clusterMembers));
      }
    }

    Collections.sort(deduplicatedRecords, new Comparator<CustomerRecord>() {
      @Override
      public int compare(CustomerRecord left, CustomerRecord right) {
        return left.id.compareTo(right.id);
      }
    });

    return new Result(groupedByMatchKey, duplicateClusters, deduplicatedRecords);
  }

  private Map<String, List<CustomerRecord>> groupByMatchKey(List<CustomerRecord> records) {
    Map<String, List<CustomerRecord>> grouped = new LinkedHashMap<String, List<CustomerRecord>>();
    for (CustomerRecord record : records) {
      String matchKey = normalizedMatchKey(record);
      if (!grouped.containsKey(matchKey)) {
        grouped.put(matchKey, new ArrayList<CustomerRecord>());
      }
      grouped.get(matchKey).add(record);
    }
    return grouped;
  }

  private CustomerRecord selectSurvivor(List<CustomerRecord> records) {
    CustomerRecord best = records.get(0);
    for (CustomerRecord candidate : records) {
      if (completenessScore(candidate) > completenessScore(best)) {
        best = candidate;
      }
    }
    return best;
  }

  private DuplicateCluster toDuplicateCluster(String matchKey, CustomerRecord survivor, List<CustomerRecord> members) {
    List<String> memberIds = new ArrayList<String>();
    List<String> mergedIds = new ArrayList<String>();
    Set<String> sourceSystems = new LinkedHashSet<String>();

    for (CustomerRecord member : members) {
      memberIds.add(member.id);
      sourceSystems.add(member.sourceSystem);
      if (!member.id.equals(survivor.id)) {
        mergedIds.add(member.id);
      }
    }

    double confidence = confidence(matchKey, members);
    return new DuplicateCluster(
        matchKey,
        survivor.id,
        memberIds,
        mergedIds,
        sourceSystems,
        confidence,
        confidence < REVIEW_THRESHOLD);
  }

  private String normalizedMatchKey(CustomerRecord record) {
    String phoneDigits = onlyDigits(record.phone);
    if (phoneDigits.length() > 7) {
      phoneDigits = phoneDigits.substring(phoneDigits.length() - 7);
    }
    if (phoneDigits.length() > 0) {
      return "phone:" + phoneDigits;
    }

    String emailIdentity = record.email.split("@")[0].replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    if (emailIdentity.length() > 0) {
      return "email:" + emailIdentity;
    }

    return "name:" + record.name.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
  }

  private int completenessScore(CustomerRecord record) {
    int score = 0;
    if (notBlank(record.id)) score += 1;
    if (notBlank(record.name)) score += 2;
    if (notBlank(record.email)) score += 3;
    if (onlyDigits(record.phone).length() >= 7) score += 3;
    if (notBlank(record.sourceSystem)) score += 1;
    if (notBlank(record.updatedAt)) score += 1;
    return score;
  }

  private double confidence(String matchKey, List<CustomerRecord> members) {
    double base = matchKey.startsWith("phone:") ? 0.91 : matchKey.startsWith("email:") ? 0.86 : 0.70;
    double value = base + Math.min(members.size(), 4) * 0.02;
    return Math.min(0.99, Math.round(value * 100.0) / 100.0);
  }

  private boolean notBlank(String value) {
    return value != null && value.trim().length() > 0;
  }

  private String onlyDigits(String value) {
    return value == null ? "" : value.replaceAll("\\D", "");
  }

  public static final class CustomerRecord {
    public final String id;
    public final String name;
    public final String email;
    public final String phone;
    public final String sourceSystem;
    public final String updatedAt;

    public CustomerRecord(String id, String name, String email, String phone, String sourceSystem, String updatedAt) {
      this.id = id;
      this.name = name;
      this.email = email;
      this.phone = phone;
      this.sourceSystem = sourceSystem;
      this.updatedAt = updatedAt;
    }
  }

  public static final class DuplicateCluster {
    public final String matchKey;
    public final String survivorId;
    public final List<String> memberIds;
    public final List<String> mergedIds;
    public final Set<String> sourceSystems;
    public final double confidence;
    public final boolean reviewRequired;

    private DuplicateCluster(
        String matchKey,
        String survivorId,
        List<String> memberIds,
        List<String> mergedIds,
        Set<String> sourceSystems,
        double confidence,
        boolean reviewRequired) {
      this.matchKey = matchKey;
      this.survivorId = survivorId;
      this.memberIds = memberIds;
      this.mergedIds = mergedIds;
      this.sourceSystems = sourceSystems;
      this.confidence = confidence;
      this.reviewRequired = reviewRequired;
    }
  }

  public static final class Result {
    public final Map<String, List<CustomerRecord>> groupedByMatchKey;
    public final List<DuplicateCluster> duplicateClusters;
    public final List<CustomerRecord> deduplicatedRecords;

    private Result(
        Map<String, List<CustomerRecord>> groupedByMatchKey,
        List<DuplicateCluster> duplicateClusters,
        List<CustomerRecord> deduplicatedRecords) {
      this.groupedByMatchKey = groupedByMatchKey;
      this.duplicateClusters = duplicateClusters;
      this.deduplicatedRecords = deduplicatedRecords;
    }
  }
}
