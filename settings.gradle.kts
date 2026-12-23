pluginManagement {
  repositories {
    google {
      content {
        includeGroupByRegex("com\\.android.*")
        includeGroupByRegex("com\\.google.*")
        includeGroupByRegex("androidx.*")
      }
    }
    // Shared GitHub runners get HTTP 429 from Maven Central. Try Google's mirror of it first there.
    if (System.getenv("GITHUB_ACTIONS") == "true") {
      maven("https://maven-central.storage-download.googleapis.com/maven2")
    }
    mavenCentral()
    gradlePluginPortal()
  }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    // Shared GitHub runners get HTTP 429 from Maven Central. Try Google's mirror of it first there.
    if (System.getenv("GITHUB_ACTIONS") == "true") {
      maven("https://maven-central.storage-download.googleapis.com/maven2")
    }
    mavenCentral()
  }
}

rootProject.name = "HermesHome"

include(":app")
