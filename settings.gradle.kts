pluginManagement {
  repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
  repositories {
    google()
    mavenCentral()
  }
}

rootProject.name = "Digitalis"

include(":app")
// Vendored from KeePassDX 4.5.9 (GPL-3.0), see NOTICE.md
include(":database")
include(":crypto")
