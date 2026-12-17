// Pass --offline --init-script gradle/offline-cache.init.gradle.kts in the build harness.
// Resolve the preloaded artifacts without changing the checkout or its verification policy.
require(startParameter.isOffline) { "The local artifact cache is for offline builds only" }

beforeSettings {
    pluginManagement.repositories.mavenLocal()
}
settingsEvaluated {
    dependencyResolutionManagement.repositories.mavenLocal()
}
