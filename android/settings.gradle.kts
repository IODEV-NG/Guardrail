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

rootProject.name = "GuardrailAndroid"
include(
    ":app",
    ":core:model",
    ":core:data",
    ":core:policy",
    ":core:designsystem",
    ":feature:auth",
    ":feature:onboarding",
    ":feature:home",
    ":feature:activity",
    ":feature:contacts",
    ":feature:settings",
    ":service:vpn",
)
