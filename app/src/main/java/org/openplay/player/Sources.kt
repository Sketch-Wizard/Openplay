package org.openplay.player

import android.content.Context
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/** Media source factory that also understands AVI files. */
fun openPlaySources(ctx: Context) = DefaultMediaSourceFactory(ctx, OpenPlayExtractors())
