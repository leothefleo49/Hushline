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

rootProject.name = "Hushline"
include(":app")

// A tiny notification generator used only for manual on-device testing; opt in with -PwithFixture=true.
if (gradle.startParameter.projectProperties["withFixture"] == "true") {
    include(":testfixture")
}
