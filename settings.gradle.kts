pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "phone-use"

include(
    ":app",
    ":core-contract",
    ":engine-safety",
    ":engine-agent",
    ":engine-control",
    ":engine-perception",
    ":engine-llm",
    ":engine-tools",
    ":engine-memory",
)
