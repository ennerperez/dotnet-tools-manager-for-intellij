package com.dotnettoolsmanager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.openapi.diagnostic.Logger;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Searches package sources through the .NET CLI so NuGet.Config and credential providers apply. */
final class NuGetPackageSearchService {
  private static final Logger LOG = Logger.getInstance(NuGetPackageSearchService.class);
  private static final Duration PROCESS_TIMEOUT = Duration.ofSeconds(90);
  private static final long SEARCH_CACHE_TTL_NANOS = Duration.ofSeconds(30).toNanos();
  private static final long VERSION_CACHE_TTL_NANOS = Duration.ofMinutes(5).toNanos();
  private static final int MAX_CACHE_ENTRIES = 128;
  private static final ConcurrentHashMap<CacheKey, CachedResult<?>> CACHE =
      new ConcurrentHashMap<>();

  record PackageMatch(String id, String version, String description) {
    @Override
    public String toString() {
      return version.isBlank() ? id : id + "  —  " + version;
    }
  }

  static List<PackageMatch> search(String query, Path workingDirectory)
      throws IOException, InterruptedException {
    String trimmedQuery = query.trim();
    if (trimmedQuery.isEmpty()) return List.of();

    Path directory = normalizeWorkingDirectory(workingDirectory);
    CacheKey key = new CacheKey(directory, "search", trimmedQuery.toLowerCase(Locale.ROOT));
    List<PackageMatch> cached = readCache(key, PackageMatch.class);
    if (cached != null) {
      LOG.debug("NuGet package search cache hit.");
      return cached;
    }

    long started = System.nanoTime();
    LOG.info("Starting NuGet package search.");
    try {
      String json = runDotnet(
          directory,
          List.of(
              "package",
              "search",
              trimmedQuery,
              "--format",
              "json",
              "--take",
              "25",
              "--verbosity",
              "quiet"));
      List<PackageMatch> matches = parseSearchResults(json, trimmedQuery);
      putCache(key, matches, SEARCH_CACHE_TTL_NANOS);
      LOG.info("NuGet package search completed in " + elapsedMillis(started) + " ms with "
          + matches.size() + " result(s).");
      return matches;
    } catch (IOException | InterruptedException exception) {
      LOG.warn("NuGet package search failed after " + elapsedMillis(started) + " ms ("
          + exception.getClass().getSimpleName() + ").");
      throw exception;
    } catch (RuntimeException exception) {
      LOG.warn("NuGet package search failed after " + elapsedMillis(started) + " ms ("
          + exception.getClass().getSimpleName() + ").");
      throw exception;
    }
  }

  static List<String> getStableVersions(String packageId, Path workingDirectory)
      throws IOException, InterruptedException {
    String normalizedId = packageId.trim();
    if (normalizedId.isEmpty()) return List.of();

    Path directory = normalizeWorkingDirectory(workingDirectory);
    CacheKey key = new CacheKey(directory, "versions", normalizedId.toLowerCase(Locale.ROOT));
    List<String> cached = readCache(key, String.class);
    if (cached != null) {
      LOG.debug("NuGet package version cache hit.");
      return cached;
    }

    long started = System.nanoTime();
    LOG.info("Starting exact NuGet package version lookup.");
    try {
      String json = runDotnet(
          directory,
          List.of(
              "package",
              "search",
              normalizedId,
              "--exact-match",
              "--format",
              "json",
              "--verbosity",
              "quiet"));
      List<String> versions = parseStableVersions(json, normalizedId);
      putCache(key, versions, VERSION_CACHE_TTL_NANOS);
      LOG.info("Exact NuGet package version lookup completed in " + elapsedMillis(started)
          + " ms with " + versions.size() + " stable version(s).");
      return versions;
    } catch (IOException | InterruptedException exception) {
      LOG.warn("Exact NuGet package version lookup failed after " + elapsedMillis(started) + " ms ("
          + exception.getClass().getSimpleName() + ").");
      throw exception;
    } catch (RuntimeException exception) {
      LOG.warn("Exact NuGet package version lookup failed after " + elapsedMillis(started) + " ms ("
          + exception.getClass().getSimpleName() + ").");
      throw exception;
    }
  }

  private static String runDotnet(Path workingDirectory, List<String> arguments)
      throws IOException, InterruptedException {
    List<String> command = new ArrayList<>();
    command.add("dotnet");
    command.addAll(arguments);
    Process process =
        new ProcessBuilder(command).directory(workingDirectory.toFile()).start();
    CompletableFuture<String> stdout = readAsync(process.getInputStream());
    CompletableFuture<String> stderr = readAsync(process.getErrorStream());

    boolean completed;
    try {
      completed = process.waitFor(PROCESS_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException exception) {
      process.destroyForcibly();
      throw exception;
    }
    if (!completed) {
      process.destroyForcibly();
      process.waitFor();
      stdout.join();
      stderr.join();
      throw new IOException("The .NET package search command timed out.");
    }

    String output = stdout.join();
    stderr.join(); // Drain diagnostics to avoid blocking; do not expose potentially sensitive feed
    // URLs.
    if (process.exitValue() != 0) {
      throw new IOException(
          "The .NET package search command failed with exit code " + process.exitValue() + ".");
    }
    return output;
  }

  private static CompletableFuture<String> readAsync(InputStream stream) {
    return CompletableFuture.supplyAsync(() -> {
      try (InputStream input = stream;
          ByteArrayOutputStream output = new ByteArrayOutputStream()) {
        input.transferTo(output);
        return output.toString(StandardCharsets.UTF_8);
      } catch (IOException exception) {
        throw new StreamReadException(exception);
      }
    });
  }

  static List<PackageMatch> parseSearchResults(String json, String query) throws IOException {
    JsonObject root = parseRoot(json);
    JsonArray searchResults = root.getAsJsonArray("searchResult");
    if (searchResults == null) return List.of();

    List<PackageMatch> matches = new ArrayList<>();
    Set<String> seenIds = new HashSet<>();
    for (JsonElement resultElement : searchResults) {
      if (!resultElement.isJsonObject()) continue;
      JsonArray packages = resultElement.getAsJsonObject().getAsJsonArray("packages");
      if (packages == null) continue;
      for (JsonElement packageElement : packages) {
        if (!packageElement.isJsonObject()) continue;
        JsonObject packageInfo = packageElement.getAsJsonObject();
        String id = readString(packageInfo, "id");
        if (id.isBlank() || !seenIds.add(id.toLowerCase(Locale.ROOT))) continue;
        matches.add(new PackageMatch(
            id, readString(packageInfo, "latestVersion"), readString(packageInfo, "description")));
      }
    }

    matches.sort(Comparator.comparingInt(match -> matchRank(query, match.id())));
    return List.copyOf(matches);
  }

  static List<String> parseStableVersions(String json, String packageId) throws IOException {
    JsonObject root = parseRoot(json);
    JsonArray searchResults = root.getAsJsonArray("searchResult");
    if (searchResults == null) return List.of();

    List<String> versions = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (JsonElement resultElement : searchResults) {
      if (!resultElement.isJsonObject()) continue;
      JsonArray packages = resultElement.getAsJsonObject().getAsJsonArray("packages");
      if (packages == null) continue;
      for (JsonElement packageElement : packages) {
        if (!packageElement.isJsonObject()) continue;
        JsonObject packageInfo = packageElement.getAsJsonObject();
        if (!readString(packageInfo, "id").equalsIgnoreCase(packageId)) continue;
        String version = readString(packageInfo, "version");
        if (version.isBlank()) version = readString(packageInfo, "latestVersion");
        if (!version.isBlank()
            && !version.contains("-")
            && seen.add(version.toLowerCase(Locale.ROOT))) {
          versions.add(version);
        }
      }
    }
    versions.sort((left, right) -> compareVersions(right, left));
    return List.copyOf(versions);
  }

  private static JsonObject parseRoot(String json) throws IOException {
    try {
      JsonElement parsed = JsonParser.parseString(json);
      if (!parsed.isJsonObject())
        throw new IOException("The .NET package search command returned invalid JSON.");
      return parsed.getAsJsonObject();
    } catch (RuntimeException exception) {
      throw new IOException("The .NET package search command returned invalid JSON.");
    }
  }

  private static Path normalizeWorkingDirectory(Path workingDirectory) {
    Path directory = workingDirectory == null ? Path.of("") : workingDirectory;
    return directory.toAbsolutePath().normalize();
  }

  private static <T> List<T> readCache(CacheKey key, Class<T> elementType) {
    CachedResult<?> entry = CACHE.get(key);
    if (entry == null) return null;
    if (System.nanoTime() - entry.createdAtNanos() >= entry.ttlNanos()) {
      CACHE.remove(key, entry);
      return null;
    }
    if (entry.values().isEmpty() || elementType.isInstance(entry.values().get(0))) {
      @SuppressWarnings("unchecked")
      List<T> values = (List<T>) entry.values();
      return values;
    }
    return null;
  }

  private static void putCache(CacheKey key, List<?> values, long ttlNanos) {
    if (CACHE.size() >= MAX_CACHE_ENTRIES) {
      CACHE
          .entrySet()
          .removeIf(entry -> System.nanoTime() - entry.getValue().createdAtNanos()
              >= entry.getValue().ttlNanos());
      if (CACHE.size() >= MAX_CACHE_ENTRIES)
        CACHE.keySet().stream().findAny().ifPresent(CACHE::remove);
    }
    CACHE.put(key, new CachedResult<>(List.copyOf(values), System.nanoTime(), ttlNanos));
  }

  static boolean isVersionLower(String candidate, String installed) {
    return compareVersions(candidate, installed) < 0;
  }

  private static int compareVersions(String left, String right) {
    String[] leftParts = left.split("\\+", 2)[0].split("-", 2);
    String[] rightParts = right.split("\\+", 2)[0].split("-", 2);
    int coreComparison = compareNumericParts(leftParts[0].split("\\."), rightParts[0].split("\\."));
    if (coreComparison != 0) return coreComparison;
    if (leftParts.length == 1 || rightParts.length == 1) {
      return Integer.compare(rightParts.length, leftParts.length);
    }
    return compareIdentifiers(leftParts[1].split("\\."), rightParts[1].split("\\."));
  }

  private static int compareNumericParts(String[] left, String[] right) {
    int partCount = Math.max(left.length, right.length);
    for (int index = 0; index < partCount; index++) {
      String leftPart = index < left.length ? left[index] : "0";
      String rightPart = index < right.length ? right[index] : "0";
      int comparison = compareIdentifiers(leftPart, rightPart);
      if (comparison != 0) return comparison;
    }
    return 0;
  }

  private static int compareIdentifiers(String[] left, String[] right) {
    int partCount = Math.min(left.length, right.length);
    for (int index = 0; index < partCount; index++) {
      int comparison = compareIdentifiers(left[index], right[index]);
      if (comparison != 0) return comparison;
    }
    return Integer.compare(left.length, right.length);
  }

  private static int compareIdentifiers(String left, String right) {
    try {
      return Long.compare(Long.parseLong(left), Long.parseLong(right));
    } catch (NumberFormatException ignored) {
      boolean leftNumeric = left.matches("\\d+");
      boolean rightNumeric = right.matches("\\d+");
      if (leftNumeric != rightNumeric) return leftNumeric ? -1 : 1;
      return left.compareToIgnoreCase(right);
    }
  }

  private static int matchRank(String query, String packageId) {
    if (packageId.equalsIgnoreCase(query)) return 0;
    if (packageId.regionMatches(true, 0, query, 0, query.length())) return 1;
    if (packageId.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) return 2;
    return 3;
  }

  private static String readString(JsonObject object, String property) {
    JsonElement value = object.get(property);
    return value == null || value.isJsonNull() ? "" : value.getAsString();
  }

  private static long elapsedMillis(long startedNanos) {
    return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
  }

  private record CacheKey(Path workingDirectory, String operation, String query) {}

  private record CachedResult<T>(List<T> values, long createdAtNanos, long ttlNanos) {}

  private static final class StreamReadException extends RuntimeException {
    private StreamReadException(IOException cause) {
      super(cause);
    }
  }
}
