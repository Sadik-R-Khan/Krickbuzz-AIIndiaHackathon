package com.krikbuzz.match;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "balls")
public class Ball {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "match_id", nullable = false, updatable = false, length = 64)
    private String matchId;

    @Column(name = "game_number", nullable = false, updatable = false)
    private int gameNumber;

    @Column(name = "seq", nullable = false, updatable = false)
    private long seq;

    @Column(name = "innings", nullable = false, updatable = false)
    private int innings;

    @Column(name = "over_number", nullable = false, updatable = false)
    private int over;

    @Column(name = "ball_in_over", nullable = false, updatable = false)
    private int ballInOver;

    @Column(name = "batsman", nullable = false, length = 80)
    private String batsman;

    @Column(name = "non_striker", nullable = false, length = 80)
    private String nonStriker;

    @Column(name = "bowler", nullable = false, length = 80)
    private String bowler;

    @Column(name = "runs_bat", nullable = false)
    private int runsBat;

    @Column(name = "extras_runs", nullable = false)
    private int extrasRuns;

    @Enumerated(EnumType.STRING)
    @Column(name = "extras_type", nullable = false, length = 16)
    private ExtraType extrasType;

    @Column(name = "is_legal", nullable = false)
    private boolean isLegal;

    @Column(name = "is_wicket", nullable = false)
    private boolean isWicket;

    @Enumerated(EnumType.STRING)
    @Column(name = "wicket_type", length = 24)
    private WicketType wicketType;

    @Column(name = "dismissed_player", length = 80)
    private String dismissedPlayer;

    @Column(name = "fielder", length = 80)
    private String fielder;

    @Column(name = "commentary", columnDefinition = "TEXT")
    private String commentary;

    @Column(name = "commentary_hinglish", columnDefinition = "TEXT")
    private String commentaryHinglish;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Ball() {
    }

    public Ball(
            UUID id,
            String matchId,
            int gameNumber,
            long seq,
            int innings,
            int over,
            int ballInOver,
            String batsman,
            String nonStriker,
            String bowler,
            int runsBat,
            int extrasRuns,
            ExtraType extrasType,
            boolean isLegal,
            boolean isWicket,
            WicketType wicketType,
            String dismissedPlayer,
            String fielder,
            String commentary,
            Instant createdAt
    ) {
        this.id = id;
        this.matchId = matchId;
        this.gameNumber = gameNumber;
        this.seq = seq;
        this.innings = innings;
        this.over = over;
        this.ballInOver = ballInOver;
        this.batsman = batsman;
        this.nonStriker = nonStriker;
        this.bowler = bowler;
        this.runsBat = runsBat;
        this.extrasRuns = extrasRuns;
        this.extrasType = extrasType;
        this.isLegal = isLegal;
        this.isWicket = isWicket;
        this.wicketType = wicketType;
        this.dismissedPlayer = dismissedPlayer;
        this.fielder = fielder;
        this.commentary = commentary;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public String getMatchId() { return matchId; }
    public int getGameNumber() { return gameNumber; }
    public long getSeq() { return seq; }
    public int getInnings() { return innings; }
    public int getOver() { return over; }
    public int getBallInOver() { return ballInOver; }
    public String getBatsman() { return batsman; }
    public String getNonStriker() { return nonStriker; }
    public String getBowler() { return bowler; }
    public int getRunsBat() { return runsBat; }
    public int getExtrasRuns() { return extrasRuns; }
    public ExtraType getExtrasType() { return extrasType; }
    public boolean isLegal() { return isLegal; }
    public boolean isWicket() { return isWicket; }
    public WicketType getWicketType() { return wicketType; }
    public String getDismissedPlayer() { return dismissedPlayer; }
    public String getFielder() { return fielder; }
    public String getCommentary() { return commentary; }
    public void setCommentary(String commentary) { this.commentary = commentary; }
    public String getCommentaryHinglish() { return commentaryHinglish; }
    public void setCommentaryHinglish(String commentaryHinglish) { this.commentaryHinglish = commentaryHinglish; }
    public Instant getCreatedAt() { return createdAt; }
    public int totalRuns() { return runsBat + extrasRuns; }
}
