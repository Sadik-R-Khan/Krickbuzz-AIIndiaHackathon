package com.krikbuzz.prediction;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PredictionScorerTest {

    /**
     * Full 3x3 matrix of (0-5, 6-10, 11+) verifying 10, 3, and 0 points.
     */
    @ParameterizedTest
    @CsvSource({
            "0-5,  0-5,  10",
            "0-5,  6-10, 3",
            "0-5,  11+,  0",
            "6-10, 0-5,  3",
            "6-10, 6-10, 10",
            "6-10, 11+,  3",
            "11+,  0-5,  0",
            "11+,  6-10, 3",
            "11+,  11+,  10"
    })
    void verifiesFullThreeByThreeMatrix(String predicted, String actual, int expectedPoints) {
        assertThat(PredictionScorer.score(predicted, actual)).isEqualTo(expectedPoints);
    }

    @Test
    void verifiesBucketBoundaryValues() {
        assertThat(PredictionScorer.bucketForRuns(0)).isEqualTo("0-5");
        assertThat(PredictionScorer.bucketForRuns(5)).isEqualTo("0-5");
        assertThat(PredictionScorer.bucketForRuns(6)).isEqualTo("6-10");
        assertThat(PredictionScorer.bucketForRuns(10)).isEqualTo("6-10");
        assertThat(PredictionScorer.bucketForRuns(11)).isEqualTo("11+");
        assertThat(PredictionScorer.bucketForRuns(36)).isEqualTo("11+");

        assertThat(PredictionScorer.scoreForRuns("0-5", 5)).isEqualTo(10);
        assertThat(PredictionScorer.scoreForRuns("0-5", 6)).isEqualTo(3);
        assertThat(PredictionScorer.scoreForRuns("6-10", 10)).isEqualTo(10);
        assertThat(PredictionScorer.scoreForRuns("6-10", 11)).isEqualTo(3);
        assertThat(PredictionScorer.scoreForRuns("0-5", 11)).isEqualTo(0);
    }

    @Test
    void rejectsInvalidBuckets() {
        assertThat(PredictionScorer.isValidBucket("0-5")).isTrue();
        assertThat(PredictionScorer.isValidBucket("6-10")).isTrue();
        assertThat(PredictionScorer.isValidBucket("11+")).isTrue();
        assertThat(PredictionScorer.isValidBucket("0-6")).isFalse();
        assertThat(PredictionScorer.isValidBucket(null)).isFalse();

        assertThatThrownBy(() -> PredictionScorer.score("invalid", "0-5"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
