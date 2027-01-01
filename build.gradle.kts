plugins {
    java
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
    id("org.owasp.dependencycheck") version "12.2.2"
}

group = "com.workmark"
version = "0.0.1-SNAPSHOT"

extra["commons-lang3.version"] = "3.22.0"
extra["log4j2.version"] = "2.25.6"
extra["postgresql.version"] = "42.7.15"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jackson")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")
    implementation("io.jsonwebtoken:jjwt-api:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.12.6")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-api:3.3.0")
    implementation("org.apache.commons:commons-csv:1.14.1")
    implementation("org.apache.poi:poi-ooxml:6.0.0")
    compileOnly("org.projectlombok:lombok")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testCompileOnly("org.projectlombok:lombok")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    annotationProcessor("org.projectlombok:lombok")
    testAnnotationProcessor("org.projectlombok:lombok")
}

tasks.withType<Test> {
    useJUnitPlatform()
    systemProperty("workmark.test.runtimeClasspath", sourceSets.test.get().runtimeClasspath.asPath)
}

tasks.named<Test>("test") {
    exclude(
        "**/LeaveAccrualMultiReplicaProcessAcceptanceTest.class",
        "**/LeaveAccrualApplicationWorkloadAcceptanceTest.class"
    )
}

tasks.register<Test>("phase33ReplicaAcceptance") {
    group = "verification"
    description = "Runs the isolated independent-JVM tenant-claim acceptance harness."
    dependsOn(tasks.named("testClasses"))
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/LeaveAccrualMultiReplicaProcessAcceptanceTest.class")
}

tasks.register<Test>("phase33WorkloadAcceptance") {
    group = "verification"
    description = "Runs isolated 1k/10k application scheduler workload acceptance tests."
    dependsOn(tasks.named("testClasses"))
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    include("**/LeaveAccrualApplicationWorkloadAcceptanceTest.class")
}

tasks.bootJar {
    archiveFileName.set("workmark-app.jar")
}

dependencyCheck {
    scanConfigurations = listOf("productionRuntimeClasspath", "testRuntimeClasspath")
    skipTestGroups = false
    failBuildOnCVSS = 7.0F
    formats = listOf("HTML", "JSON")
    nvd.apiKey = System.getenv("NVD_API_KEY")
}
