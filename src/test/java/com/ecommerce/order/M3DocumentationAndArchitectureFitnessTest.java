package com.ecommerce.order;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Week 12 / Milestone 3 fitness functions. {@code ./mvnw verify} checks both that the domain is still pure Java
 * and that the M3 architecture documentation exists, is complete and has no placeholder left in it.
 * <p>
 * Paths are relative to the Maven base directory, which is Surefire's working directory.
 */
@AnalyzeClasses(packages = "com.ecommerce.order", importOptions = ImportOption.DoNotIncludeTests.class)
class M3DocumentationAndArchitectureFitnessTest {

    private static final Path ARC42 = Path.of("docs/arc42/index.md");
    private static final Path RISKS = Path.of("docs/arc42/risks.md");
    private static final Path ATAM = Path.of("docs/atam-walk.md");
    private static final Path M3_ARCHIVE = Path.of("docs/m3-architecture-document.md");
    private static final Path ADR_DIR = Path.of("docs/adr");

    private static final Pattern PLACEHOLDER = Pattern.compile("\\b(TBD|TODO|FIXME)\\b");
    private static final Pattern ADR_FILE = Pattern.compile("\\d{4}-[a-z0-9-]+\\.md");
    private static final Pattern ADR_TITLE = Pattern.compile("^# ADR-\\d{4}: (.+)$", Pattern.MULTILINE);

    /** The handout rule: the domain stays free of Spring, Resilience4j and persistence frameworks. */
    @ArchTest
    static final ArchRule domainMustRemainPureJava = noClasses()
            .that().resideInAPackage("com.ecommerce.order.domain..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..", "io.github.resilience4j..", "jakarta.persistence..");

    @Test
    @DisplayName("M3 documents exist, are substantial and contain no placeholder")
    void m3DocumentationArtifactsAreCompleteAndHonest() throws IOException {
        for (Path doc : List.of(ARC42, RISKS, ATAM, M3_ARCHIVE)) {
            assertThat(doc).exists();
            String text = read(doc);
            assertThat(text.length()).as("%s is too short to be real documentation", doc).isGreaterThan(300);
            Matcher placeholder = PLACEHOLDER.matcher(text);
            assertThat(placeholder.find())
                    .as("%s still contains the placeholder '%s'", doc, placeholder.hasMatch() ? placeholder.group() : "")
                    .isFalse();
        }
        assertThat(adrFiles()).as("at least three ADRs").hasSizeGreaterThanOrEqualTo(3);
    }

    @Test
    @DisplayName("arc42 names all 12 sections and section 9 links every ADR")
    void arc42HasTwelveSectionsAndIndexesEveryAdr() throws IOException {
        String arc42 = read(ARC42);
        IntStream.rangeClosed(1, 12).forEach(section ->
                assertThat(arc42).as("arc42 section %d heading", section)
                        .containsPattern("(?m)^## " + section + "\\. \\S"));

        String sectionNine = arc42.substring(arc42.indexOf("## 9. "), arc42.indexOf("## 10. "));
        for (Path adr : adrFiles()) {
            assertThat(sectionNine).as("section 9 links %s", adr.getFileName())
                    .contains("../adr/" + adr.getFileName());
        }
    }

    @Test
    @DisplayName("Every ADR has a title of at most five words and a Status section")
    void everyAdrHasAShortTitleAndAStatus() throws IOException {
        for (Path adr : adrFiles()) {
            String text = read(adr);
            Matcher title = ADR_TITLE.matcher(text);
            assertThat(title.find()).as("%s starts with '# ADR-NNNN: Title'", adr.getFileName()).isTrue();
            assertThat(title.group(1).trim().split("\\s+"))
                    .as("title of %s has at most five words", adr.getFileName())
                    .hasSizeLessThanOrEqualTo(5);
            assertThat(text).as("%s has a Status section", adr.getFileName()).containsPattern("(?m)^## Status\\s*$");
        }
    }

    @Test
    @DisplayName("risks.md lists 3 to 5 live risks and the ATAM walk names 3 trade-offs with 2 mitigations each")
    void risksAndTradeOffsAreWithinTheRequiredBounds() throws IOException {
        long risks = read(RISKS).lines().filter(line -> line.matches("^## RISK-\\d{2}: .+")).count();
        assertThat(risks).as("live risks in risks.md").isBetween(3L, 5L);

        String atam = read(ATAM);
        String[] tradeOffs = atam.split("(?m)^### Trade-off \\d: ");
        assertThat(tradeOffs).as("three trade-off sections").hasSize(4);
        for (int i = 1; i < tradeOffs.length; i++) {
            String section = tradeOffs[i].split("(?m)^## ")[0];
            assertThat(section).as("trade-off %d has mitigation 1", i).containsPattern("(?m)^1\\. \\*\\*");
            assertThat(section).as("trade-off %d has mitigation 2", i).containsPattern("(?m)^2\\. \\*\\*");
        }
    }

    @Test
    @DisplayName("The M3 archive pins a commit hash and the running URLs")
    void m3ArchivePinsCommitAndUrls() throws IOException {
        String archive = read(M3_ARCHIVE);
        assertThat(archive).containsPattern("`[0-9a-f]{7,40}`");
        assertThat(archive).contains("http://localhost:8080/swagger-ui.html", "http://localhost:8080/actuator/health");
    }

    private static List<Path> adrFiles() throws IOException {
        try (Stream<Path> files = Files.list(ADR_DIR)) {
            return files.filter(path -> ADR_FILE.matcher(path.getFileName().toString()).matches()).sorted().toList();
        }
    }

    private static String read(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
