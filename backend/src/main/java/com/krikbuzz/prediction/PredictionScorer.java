package com.krikbuzz.prediction;

import java.util.Set;

/**
 * Pure Java, stateless over-runs bucket prediction scorer.
 * Intentionally has zero Spring or JPA dependencies.
 *
 * Buckets:
 *   "0-5"  -> index 0
 *   "6-10" -> index 1
 *   "11+"  -> index 2
 *
 * Scoring:
 *   exact match (diff == 0)     -> 10 points
 *   adjacent bucket (diff == 1) -> 3 points
 *   otherwise                   -> 0 points
 */
public final class PredictionScorer {

    public static final String BUCKET_LOW = "0-5";
    public static final String BUCKET_MID = "6-10";
    public static final String BUCKET_HIGH = "11+";

    public static final int EXACT_POINTS = 10;
    public static final int ADJACENT_POINTS = 3;
    public static final int MISS_POINTS = 0;

    private static final Set<String> VALID_BUCKETS = Set.of(BUCKET_LOW, BUCKET_MID, BUCKET_HIGH);

    private PredictionScorer() {
    }

    public static boolean isValidBucket(String bucket) {
        return bucket != null && VALID_BUCKETS.contains(bucket.trim());
    }

    public static String bucketForRuns(int totalRuns) {
        if (totalRuns <= 5) {
            return BUCKET_LOW;
        }
        if (totalRuns <= 10) {
            return BUCKET_MID;
        }
        return BUCKET_HIGH;
    }

    public static int bucketIndex(String bucket) {
        if (bucket == null) {
            throw new IllegalArgumentException("Bucket cannot be null");
        }
        return switch (bucket.trim()) {
            case BUCKET_LOW -> 0;
            case BUCKET_MID -> 1;
            case BUCKET_HIGH -> 2;
            default -> throw new IllegalArgumentException("Invalid bucket: " + bucket + " (must be 0-5, 6-10, or 11+)");
        };
    }

    public static int score(String predictedBucket, String actualBucket) {
        int diff = Math.abs(bucketIndex(predictedBucket) - bucketIndex(actualBucket));
        return switch (diff) {
            case 0 -> EXACT_POINTS;
            case 1 -> ADJACENT_POINTS;
            default -> MISS_POINTS;
        };
    }

    public static int scoreForRuns(String predictedBucket, int actualRuns) {
        return score(predictedBucket, bucketForRuns(actualRuns));
    }
}
