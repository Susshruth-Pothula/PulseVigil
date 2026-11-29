package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class CheckRegionsTest {

    @Test
    void keepsTheOrderAndTrimsSpaces() {
        CheckRegions regions = new CheckRegions(List.of("eu-central", " us-east ", "ap-south"));

        assertThat(regions.all()).containsExactly("eu-central", "us-east", "ap-south");
    }

    @Test
    void sameRegionTwiceIsRejected() {
        assertThatThrownBy(() -> new CheckRegions(List.of("eu-central", "eu-central")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("listed twice");
    }

    @Test
    void noRegionsIsRejected() {
        assertThatThrownBy(() -> new CheckRegions(List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least one region");
    }

    @Test
    void namesThatDontFitAKeyAreRejected() {
        for (String bad : List.of("", "EU-Central", "eu central", "-eu", "eu:central", "x".repeat(33))) {
            assertThatThrownBy(() -> CheckRegions.validName(bad))
                    .as("'%s'", bad)
                    .isInstanceOf(IllegalStateException.class);
        }
        assertThat(CheckRegions.validName("x".repeat(32))).hasSize(32);
        assertThat(CheckRegions.validName("local")).isEqualTo("local");
    }
}
