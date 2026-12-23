package com.dotnettoolsmanager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class NuGetPackageSearchService {
  private static final String SEARCH_ENDPOINT = "https://azuresearch-usnc.nuget.org/query";
  private static final HttpClient HTTP_CLIENT =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

  record PackageMatch(String id, String version, String description) {
    @Override
    public String toString() {
      return version.isBlank() ? id : id + "  —  " + version;
    }
  }

  static List<PackageMatch> search(String query) throws IOException, InterruptedException {
    String trimmedQuery = query.trim();
    if (trimmedQuery.isEmpty()) return List.of();

    String encodedQuery = URLEncoder.encode(trimmedQuery, StandardCharsets.UTF_8);
    URI uri = URI.create(SEARCH_ENDPOINT + "?q=" + encodedQuery + "&prerelease=false&take=25");
    HttpRequest request = HttpRequest.newBuilder(uri)
        .timeout(Duration.ofSeconds(15))
        .header("Accept", "application/json")
        .GET()
        .build();

    HttpResponse<String> response =
        HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new IOException("NuGet search returned HTTP " + response.statusCode() + ".");
    }

    return parseSearchResponse(response.body(), trimmedQuery);
  }

  static List<PackageMatch> parseSearchResponse(String json, String query) {
    String trimmedQuery = query.trim();
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();
    JsonArray data = root.getAsJsonArray("data");
    if (data == null) return List.of();

    List<PackageMatch> matches = new ArrayList<>();
    for (JsonElement element : data) {
      if (!element.isJsonObject()) continue;
      JsonObject packageInfo = element.getAsJsonObject();
      String id = readString(packageInfo, "id");
      if (id.isBlank()) continue;
      matches.add(new PackageMatch(
          id, readString(packageInfo, "version"), readString(packageInfo, "description")));
    }

    matches.sort(Comparator.comparingInt(match -> matchRank(trimmedQuery, match.id())));
    return List.copyOf(matches);
  }

  static List<String> getStableVersions(String packageId) throws IOException, InterruptedException {
    String normalizedId = packageId.trim().toLowerCase(Locale.ROOT);
    if (normalizedId.isEmpty()) return List.of();

    String encodedId = URLEncoder.encode(normalizedId, StandardCharsets.UTF_8).replace("+", "%20");
    URI uri = URI.create("https://api.nuget.org/v3-flatcontainer/" + encodedId + "/index.json");
    HttpRequest request = HttpRequest.newBuilder(uri)
        .timeout(Duration.ofSeconds(15))
        .header("Accept", "application/json")
        .GET()
        .build();
    HttpResponse<String> response =
        HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new IOException("NuGet version lookup returned HTTP " + response.statusCode() + ".");
    }

    return parseStableVersions(response.body());
  }

  static List<String> parseStableVersions(String json) {
    JsonArray versions = JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("versions");
    if (versions == null) return List.of();
    List<String> stableVersions = new ArrayList<>();
    for (JsonElement element : versions) {
      if (!element.isJsonNull()) {
        String version = element.getAsString();
        if (!version.contains("-")) stableVersions.add(version);
      }
    }
    stableVersions.sort((left, right) -> compareStableVersions(right, left));
    return List.copyOf(stableVersions);
  }

  private static int compareStableVersions(String left, String right) {
    String[] leftParts = left.split("[.+-]");
    String[] rightParts = right.split("[.+-]");
    int partCount = Math.max(leftParts.length, rightParts.length);
    for (int index = 0; index < partCount; index++) {
      String leftPart = index < leftParts.length ? leftParts[index] : "0";
      String rightPart = index < rightParts.length ? rightParts[index] : "0";
      int comparison;
      try {
        comparison = Long.compare(Long.parseLong(leftPart), Long.parseLong(rightPart));
      } catch (NumberFormatException ignored) {
        comparison = leftPart.compareToIgnoreCase(rightPart);
      }
      if (comparison != 0) return comparison;
    }
    return left.compareToIgnoreCase(right);
  }

  private static int matchRank(String query, String packageId) {
    if (packageId.equalsIgnoreCase(query)) return 0;
    if (packageId.startsWith(query)) return 1;
    if (packageId.toLowerCase().contains(query.toLowerCase())) return 2;
    return 3;
  }

  private static String readString(JsonObject object, String property) {
    JsonElement value = object.get(property);
    return value == null || value.isJsonNull() ? "" : value.getAsString();
  }
}
