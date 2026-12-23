package com.krikbuzz.match;

public enum WicketType {
    BOWLED,
    CAUGHT,
    LBW,
    RUN_OUT,
    STUMPED,
    HIT_WICKET;

    public boolean creditsBowler() {
        return this != RUN_OUT;
    }
}
