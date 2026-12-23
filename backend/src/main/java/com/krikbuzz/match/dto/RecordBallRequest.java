package com.krikbuzz.match.dto;

import com.krikbuzz.match.ExtraType;
import com.krikbuzz.match.WicketType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RecordBallRequest(
        @NotBlank(message = "batsman is required")
        @Size(max = 80)
        String batsman,

        @NotBlank(message = "nonStriker is required")
        @Size(max = 80)
        String nonStriker,

        @NotBlank(message = "bowler is required")
        @Size(max = 80)
        String bowler,

        @Min(0) @Max(6)
        int runsBat,

        @Min(0) @Max(5)
        int extrasRuns,

        @NotNull(message = "extrasType is required")
        ExtraType extrasType,

        boolean isWicket,

        WicketType wicketType,

        @Size(max = 80)
        String dismissedPlayer,

        @Size(max = 80)
        String fielder
) {
}
