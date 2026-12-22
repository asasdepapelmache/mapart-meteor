plugins {
    alias(libs.plugins.fabric.loom)
}

base {
    archivesName = providers.gradleProperty("archives_base_name").get()
    version = libs.versions.mod.version.get()
    group = providers.gradleProperty("maven_group").get()
}

repositories {
    maven {
        name = "meteor-maven"
        url = uri("https://maven.meteordev.org/releases")
    }
    maven {
        name = "meteor-maven-snapshots"
        url = uri("https://maven.meteordev.org/snapshots")
    }
    exclusiveContent {
        forRepository {
            maven {
                name = "modrinth"
                url = uri("https://api.modrinth.com/maven")
            }
        }
        filter { includeGroup("maven.modrinth") }
    }
}

val gametest: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
}
loom.createRemapConfigurations(gametest)

dependencies {
    // Fabric
    minecraft(libs.minecraft)
    mappings(variantOf(libs.yarn) { classifier("v2") })
    modImplementation(libs.fabric.loader)

    // Meteor
    modImplementation(libs.meteor.client)

    // Litematica (obrigatorio: e de onde vem a schematic)
    modImplementation(libs.litematica)
    modImplementation(libs.malilib)

    // Baritone (opcional em tempo de execucao)
    modCompileOnly(libs.baritone)

    // Testes no jogo: ./gradlew mapartTest [-PnoBaritone] [-Ponly=...]
    "modGametestImplementation"(libs.fabric.api)
    "productionRuntimeMods"(libs.fabric.api)
    "productionRuntimeMods"(libs.meteor.client)
    "productionRuntimeMods"(libs.litematica)
    "productionRuntimeMods"(libs.malilib)
    if (!providers.gradleProperty("noBaritone").isPresent) "productionRuntimeMods"(libs.baritone)
}

// Abre o jogo com os jars finais, como na pasta mods, e constroi mapas de teste.
val gametestJar by tasks.registering(Jar::class) {
    from(gametest.output)
    archiveClassifier = "gametest-dev"
    destinationDirectory = layout.buildDirectory.dir("devlibs")
}
val remapGametestJar by tasks.registering(net.fabricmc.loom.task.RemapJarTask::class) {
    inputFile = gametestJar.flatMap { it.archiveFile }
    classpath.from(gametest.compileClasspath)
    addNestedDependencies = false
    archiveClassifier = "gametest"
    destinationDirectory = layout.buildDirectory.dir("devlibs")
}
tasks.register<net.fabricmc.loom.task.prod.ClientProductionRunTask>("mapartTest") {
    mods.from(remapGametestJar)
    jvmArgs.add("-Dfabric.client.gametest")
    // Roda so os mapas com esse nome: -Ponly="Walk stairs"
    providers.gradleProperty("only").orNull?.let { jvmArgs.add("-Dmapart.only=$it") }
    runDir = layout.buildDirectory.dir("run/mapartTest")
}

tasks {
    processResources {
        val propertyMap = mapOf(
            "version" to project.version,
            "mc_version" to libs.versions.minecraft.get()
        )

        inputs.properties(propertyMap)

        filteringCharset = "UTF-8"

        filesMatching("fabric.mod.json") {
            expand(propertyMap)
        }
    }

    jar {
        inputs.property("archivesName", project.base.archivesName.get())

        from("LICENSE") {
            rename { "${it}_${inputs.properties["archivesName"]}" }
        }
    }

    java {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release = 21
        options.compilerArgs.add("-Xlint:deprecation")
        options.compilerArgs.add("-Xlint:unchecked")
    }
}
