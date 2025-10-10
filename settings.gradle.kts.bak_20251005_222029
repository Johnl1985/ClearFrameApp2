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
        // <<< THIS BLOCK IS THE FIX >>>
        flatDir {
            dirs("app/libs")
        }
    }
}
rootProject.name = "ClearFrameApp2"
include(":app")