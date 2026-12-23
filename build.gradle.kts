plugins {
  id("org.jetbrains.intellij") version "1.17.4"
  id("com.diffplug.spotless") version "8.10.2"
}

group = "com.dotnettoolsmanager"

val pluginVersion =
  providers
    .gradleProperty("pluginVersion")
    .orElse(providers.environmentVariable("GitVersion_SemVer"))
    .orElse(providers.environmentVariable("GITVERSION_SEMVER"))
    .orElse("0.1.0")

version = pluginVersion.get()

val riderVersion = providers.gradleProperty("riderVersion").orElse("2023.1")
val riderSandboxDir =
  providers
    .gradleProperty("riderSandboxDir")
    .orElse(
      layout.buildDirectory.dir("idea-sandboxes/${riderVersion.get()}").get().asFile.absolutePath
    )

repositories { mavenCentral() }

dependencies {
  testImplementation(platform("org.junit:junit-bom:6.1.3"))
  testImplementation("org.junit.jupiter:junit-jupiter")
  testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test { useJUnitPlatform() }

intellij {
  version.set(riderVersion)
  type.set("RD")
  downloadSources.set(true)
  updateSinceUntilBuild.set(false)
  sandboxDir = riderSandboxDir.get()
}

java {
  sourceCompatibility = JavaVersion.VERSION_17
  targetCompatibility = JavaVersion.VERSION_17
}

spotless {
  java { palantirJavaFormat("2.103.0").style("GOOGLE") }
  kotlinGradle { ktfmt("0.54").googleStyle() }
  format("text") {
    target("*.md", "*.yml", ".github/workflows/*.yml", "src/main/resources/**/*.json", "tests/*.sh")
    trimTrailingWhitespace()
    endWithNewline()
  }
}

tasks { buildSearchableOptions { enabled = false } }
