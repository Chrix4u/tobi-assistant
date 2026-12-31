pluginManagement {
    repositories {
        google()
        mavenCentral()
        // Public Maven-Central mirror used as a fallback when central rate-limits
        // CI runners (HTTP 429). Artifacts are byte-identical.
        maven(url = "https://repo.huaweicloud.com/repository/maven")
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven(url = "https://repo.huaweicloud.com/repository/maven")
    }
}
rootProject.name = "TobiAssistant"
include(":app")
