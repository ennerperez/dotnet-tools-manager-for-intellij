package com.dotnettoolsmanager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class NuGetPackageSearchServiceTest {
  @Test
  void parsesAndRanksExactPrefixAndPartialPackageMatches() throws Exception {
    List<NuGetPackageSearchService.PackageMatch> matches =
        NuGetPackageSearchService.parseSearchResults("""
            {
              "searchResult": [
                { "sourceName": "nuget.org", "packages": [
                  { "id": "Newtonsoft.Json", "latestVersion": "13.0.3", "description": "JSON" },
                  { "id": "Newton", "latestVersion": "1.0.0" },
                  { "id": "Some.Newton.Tool", "description": "Tool" },
                  { "id": "", "latestVersion": "1.0.0" },
                  null
                ] }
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
  void filtersPrereleaseVersionsAndSortsStableVersionsNumerically() throws Exception {
    List<String> versions = NuGetPackageSearchService.parseStableVersions("""
            {
              "searchResult": [
                { "packages": [
                  { "id": "Newtonsoft.Json", "version": "2.9.0" },
                  { "id": "Newtonsoft.Json", "version": "10.0.0" },
                  { "id": "Newtonsoft.Json", "version": "2.10.0" },
                  { "id": "Newtonsoft.Json", "version": "3.0.0-preview.1" },
                  null
                ] }
              ]
            }
            """, "Newtonsoft.Json");

    assertEquals(List.of("10.0.0", "2.10.0", "2.9.0"), versions);
  }

  @Test
  void returnsEmptyResultsWhenSearchQueryIsBlank() throws Exception {
    assertTrue(NuGetPackageSearchService.search("  ", Path.of(".")).isEmpty());
  }

  @Test
  void detectsDowngradesWithSemanticVersionOrdering() {
    assertTrue(NuGetPackageSearchService.isVersionLower("2.9.0", "2.10.0"));
    assertFalse(NuGetPackageSearchService.isVersionLower("2.10.0", "2.9.0"));
    assertFalse(NuGetPackageSearchService.isVersionLower("3.0.0", "3.0.0-preview.1"));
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
