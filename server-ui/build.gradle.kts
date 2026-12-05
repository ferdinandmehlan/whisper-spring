import de.cronn.pnpm.task.PlaywrightTestTask
import de.cronn.pnpm.task.PnpmExecTask
import de.cronn.pnpm.task.PnpmRunTask
import de.cronn.pnpm.task.PnpmTask

plugins {
    alias(libs.plugins.pnpmGradle)
}

prettier {
    includes(
        "src/**/*.svelte",
        "src/**/*.css",
        "src/**/*.html",
        "tests/**/*.ts",
        "*.js",
        "*.yaml",
    )
}

eslint {
    includes(
        "src/**/*.svelte",
        "tests/**/*.ts",
        "*.js",
    )
}

val playwrightBrowsersPath = file("$projectDir/.gradle/playwright")

fun Project.inputFiles() =
    listOf(
        fileTree("$projectDir/tests") { include("**/*") },
        fileTree("$projectDir/src") { include("**/*") },
        fileTree("$projectDir/static") { include("**/*") },
        file("$projectDir/eslint.config.js"),
        file("$projectDir/.prettierrc"),
        file("$projectDir/.prettierignore"),
        file("$projectDir/package.json"),
        file("$projectDir/playwright.config.ts"),
        file("$projectDir/tsconfig.json"),
        file("$projectDir/vite.config.ts"),
    )

/*
 * Clean
 */

tasks.register<Delete>("cleanSvelte") {
    group = "build"
    description = "Clean Svelte-specific build artifacts and dependencies"
    delete("$projectDir/node_modules")
    delete("$projectDir/.svelte-kit")
}

tasks.named("clean").configure {
    dependsOn("cleanSvelte")
}

/*
 * Svelte
 */

tasks.register<PnpmRunTask>("dev") {
    group = "build"
    description = "Start the development server"
    script = "dev"
    environment.put("APP_VERSION", libs.versions.project.get())
}

tasks.register<PnpmRunTask>("compile") {
    group = "build"
    description = "Build the Svelte application for production"
    script = "build"
    inputs.files(inputFiles())
    outputs.dir("$projectDir/build")
    outputs.dir("$projectDir/.svelte-kit/output")
    environment.put("APP_VERSION", libs.versions.project.get())
}

tasks.named("assemble").configure {
    dependsOn("compile")
}

/*
 * Check
 */

tasks.register<PnpmRunTask>("svelteCheck") {
    group = "verification"
    description = "Run Svelte type checking"
    script = "svelte:check"
    inputs.files(inputFiles())
    outputs.upToDateWhen { false }
}

// The pnpm plugin registers `compileTypescript` from the tsconfig.json and `vitestTest`
// Disable these, since we don't use them
tasks.named("compileTypescript").configure { enabled = false }
tasks.named("vitestTest").configure { enabled = false }

tasks.named("playwrightInstall", PnpmExecTask::class.java) {
    environment.put("PLAYWRIGHT_BROWSERS_PATH", "$playwrightBrowsersPath")
}

tasks.named("playwrightTest", PlaywrightTestTask::class.java) {
    environment.put("PLAYWRIGHT_BROWSERS_PATH", "$playwrightBrowsersPath")
    dependsOn(":server:composeUp")
    finalizedBy(":server:composeDown")
}

tasks.named("check").configure {
    dependsOn("svelteCheck", tasks.named("playwrightTest"))
}

/*
 * Dependency Updates
 */

tasks.register<PnpmTask>("nodeUpdate") {
    description = "Updates Node.js to the latest version"
    arguments = listOf("runtime", "set", "node", "latest")
}

tasks.register<PnpmTask>("pnpmUpdate") {
    description = "Updates pnpm to the latest version"
    environment.put("PNPM_CONFIG_MINIMUM_RELEASE_AGE", "10080")
    arguments = listOf("self-update")
}

tasks.register<PnpmTask>("updateDependencies") {
    description = "Updates all node dependencies to their latest versions"
    dependsOn("nodeUpdate", "pnpmUpdate")
    arguments = listOf("update", "--latest")
}
