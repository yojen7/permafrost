// For an offline build from a preloaded local Maven cache: --offline --init-script gradle/offline-cache.init.gradle.kts
// Resolve the preloaded artifacts without changing the checkout or its verification policy.
require(startParameter.isOffline) { "The local artifact cache is for offline builds only" }

beforeSettings {
    pluginManagement.repositories.mavenLocal()
}
settingsEvaluated {
    dependencyResolutionManagement.repositories.mavenLocal()
}
