package com.craftforge.app.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import com.craftforge.app.R

/** На полегшених прошивках програми «Файли» буває немає, і без перевірки застосунок закрився б. */
internal fun <T> ActivityResultLauncher<T>.launchOrTell(context: Context, input: T) = try {
    launch(input)
} catch (_: ActivityNotFoundException) {
    Toast.makeText(context, R.string.no_files_app, Toast.LENGTH_LONG).show()
}
