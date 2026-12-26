package com.sizylift.backend.funnel.dto;

import java.util.UUID;
import jakarta.validation.constraints.*;

public record FunnelEvent(
        @NotNull UUID id, @NotNull UUID visitor, @NotNull Event event, @NotNull Device device,
        @NotNull @Pattern(regexp = FunnelEvent.TAG) String source,
        @NotNull @Pattern(regexp = FunnelEvent.TAG) String campaign,
        @NotNull @Pattern(regexp = FunnelEvent.TAG) String content,
        @Min(0) @Max(600) Integer second) {
    public static final String TAG = "[\\p{L}\\p{N}_. +~-]{0,80}";
    public enum Device { ANDROID, IOS, DESKTOP }
    public enum Event {
        VIEW, GUIDE_VIEW, STORE, GUIDE, DIARY, WEB, BACK, PLAY, SOUND, FULLSCREEN,
        Q25, Q50, Q75, COMPLETE, EXIT, GUIDE_PLAY, GUIDE_FULLSCREEN, GUIDE_COMPLETE
    }

    @AssertTrue
    public boolean isPositionValid() {
        return (event == Event.EXIT) == (second != null);
    }
}
