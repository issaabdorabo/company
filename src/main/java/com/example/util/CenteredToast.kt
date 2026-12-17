package com.example.util

import android.content.Context
import android.view.Gravity
import android.widget.Toast

/**
 * Creates a platform toast with a consistent centered position.
 * The Activity-level Compose SnackbarHost provides the richer styled
 * presentation for validation and ViewModel messages.
 */
fun makeCenteredToast(
    context: Context,
    message: CharSequence,
    duration: Int
): Toast = Toast.makeText(context, message, duration).apply {
    setGravity(Gravity.CENTER, 0, 0)
}
