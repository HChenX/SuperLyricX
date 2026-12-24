package com.hchen.superlyricx.service.utils;

import android.media.session.PlaybackState;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.hchen.superlyricx.kernel.orchestrate.PlaybackSignal;

public final class PlaybackStates {
    private PlaybackStates() {
    }

    @Nullable
    public static com.hchen.superlyricapi.model.PlaybackState toV4(int state) {
        return switch (state) {
            case PlaybackState.STATE_PLAYING,
                 PlaybackState.STATE_FAST_FORWARDING,
                 PlaybackState.STATE_REWINDING,
                 PlaybackState.STATE_SKIPPING_TO_NEXT,
                 PlaybackState.STATE_SKIPPING_TO_PREVIOUS ->
                com.hchen.superlyricapi.model.PlaybackState.PLAYING;
            case PlaybackState.STATE_PAUSED -> com.hchen.superlyricapi.model.PlaybackState.PAUSED;
            case PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING ->
                com.hchen.superlyricapi.model.PlaybackState.BUFFERING;
            case PlaybackState.STATE_STOPPED -> com.hchen.superlyricapi.model.PlaybackState.STOPPED;
            case PlaybackState.STATE_ERROR -> com.hchen.superlyricapi.model.PlaybackState.ERROR;
            default -> null;
        };
    }

    @NonNull
    public static PlaybackSignal toSignal(int state) {
        return switch (state) {
            case PlaybackState.STATE_PLAYING -> PlaybackSignal.PLAYING;
            case PlaybackState.STATE_PAUSED -> PlaybackSignal.PAUSED;
            case PlaybackState.STATE_STOPPED -> PlaybackSignal.STOPPED;
            case PlaybackState.STATE_ERROR -> PlaybackSignal.ERROR;
            case PlaybackState.STATE_NONE -> PlaybackSignal.UNKNOWN;
            default -> PlaybackSignal.ACTIVE;
        };
    }
}
