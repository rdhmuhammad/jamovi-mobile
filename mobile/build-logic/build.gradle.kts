plugins {
    `kotlin-dsl`
}

dependencies {
    implementation("org.yaml:snakeyaml:2.3")
}

gradlePlugin {
    plugins {
        create("jamoviYamlCodegen") {
            id = "org.jamovi.mobile.yamlcodegen"
            implementationClass = "org.jamovi.mobile.codegen.JamoviYamlCodegenPlugin"
        }
    }
}
