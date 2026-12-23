package com.dotnettoolsmanager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class NuGetPackageSearchServiceTest {
  @Test
  void parsesAndRanksExactPrefixAndPartialPackageMatches() {
    List<NuGetPackageSearchService.PackageMatch> matches =
        NuGetPackageSearchService.parseSearchResponse("""
            {
              "data": [
                { "id": "Newtonsoft.Json", "version": "13.0.3", "description": "JSON" },
                { "id": "Newton", "version": "1.0.0" },
                { "id": "Some.Newton.Tool", "description": "Tool" },
                { "id": "", "version": "1.0.0" },
                null
              ]
            }
            """, "Newton");

    assertEquals(
        List.of("Newton", "Newtonsoft.Json", "Some.Newton.Tool"),
        matches.stream().map(NuGetPackageSearchService.PackageMatch::id).toList());
    assertEquals("", matches.get(2).version());
    assertEquals("Tool", matches.get(2).description());
  }

  @Test
  void filtersPrereleaseVersionsAndSortsStableVersionsNumerically() {
    List<String> versions = NuGetPackageSearchService.parseStableVersions("""
            {
              "versions": [
                "2.9.0",
                "10.0.0",
                "2.10.0",
                "3.0.0-preview.1",
                null
              ]
            }
            """);

    assertEquals(List.of("10.0.0", "2.10.0", "2.9.0"), versions);
  }

  @Test
  void returnsEmptyResultsWhenSearchQueryIsBlank() throws Exception {
    assertTrue(NuGetPackageSearchService.search("  ").isEmpty());
  }

  @Test
  void formatsPackageMatchWithOptionalVersion() {
    assertEquals(
        "Newtonsoft.Json  —  13.0.3",
        new NuGetPackageSearchService.PackageMatch("Newtonsoft.Json", "13.0.3", "JSON").toString());
    assertEquals(
        "Newtonsoft.Json",
        new NuGetPackageSearchService.PackageMatch("Newtonsoft.Json", "", "JSON").toString());
  }
}
