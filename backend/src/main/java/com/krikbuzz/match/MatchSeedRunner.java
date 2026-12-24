package com.krikbuzz.match;

import com.krikbuzz.config.AppProperties;
import com.krikbuzz.match.dto.RecordBallRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@Order(2)
public class MatchSeedRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(MatchSeedRunner.class);

    private final MatchService matchService;
    private final BallRepository ballRepository;
    private final AppProperties properties;

    public MatchSeedRunner(MatchService matchService, BallRepository ballRepository, AppProperties properties) {
        this.matchService = matchService;
        this.ballRepository = ballRepository;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.seed().enabled()) {
            return;
        }
        Match demo = matchService.ensureDemoMatchExists();
        if (ballRepository.findByMatchIdAndGameNumberOrderBySeqAsc(demo.getId(), demo.getGameNumber()).isEmpty()) {
            List<SeedBall> seedBalls = List.of(
                    new SeedBall(new RecordBallRequest("R. Sharma", "Y. Jaiswal", "M. Starc", 4, 0, ExtraType.NONE, false, null, null, null),
                            "Crisp cover drive from R. Sharma races to the boundary for four."),
                    new SeedBall(new RecordBallRequest("R. Sharma", "Y. Jaiswal", "M. Starc", 1, 0, ExtraType.NONE, false, null, null, null),
                            "Tucked off the hips for a comfortable single."),
                    new SeedBall(new RecordBallRequest("Y. Jaiswal", "R. Sharma", "M. Starc", 0, 1, ExtraType.WIDE, false, null, null, null),
                            "Strays down the leg side, called a wide."),
                    new SeedBall(new RecordBallRequest("Y. Jaiswal", "R. Sharma", "M. Starc", 6, 0, ExtraType.NONE, false, null, null, null),
                            "Launched cleanly over deep mid-wicket for six!"),
                    new SeedBall(new RecordBallRequest("Y. Jaiswal", "R. Sharma", "M. Starc", 0, 0, ExtraType.NONE, true, WicketType.CAUGHT, "Y. Jaiswal", "G. Maxwell"),
                            "Top-edged pull and G. Maxwell takes a safe catch."),
                    new SeedBall(new RecordBallRequest("V. Kohli", "R. Sharma", "M. Starc", 2, 0, ExtraType.NONE, false, null, null, null),
                            "Driven through extra cover for two runs."),
                    new SeedBall(new RecordBallRequest("V. Kohli", "R. Sharma", "M. Starc", 1, 0, ExtraType.NONE, false, null, null, null),
                            "Nudged into mid-wicket for a single to finish over 1.")
            );
            for (SeedBall sb : seedBalls) {
                matchService.recordBallInternal(demo.getId(), sb.request(), sb.commentary(), false);
            }
            log.info("Seeded always-live match 'demo' with {} balls (over 1 complete)", seedBalls.size());
        }
    }

    private record SeedBall(RecordBallRequest request, String commentary) {}
}
