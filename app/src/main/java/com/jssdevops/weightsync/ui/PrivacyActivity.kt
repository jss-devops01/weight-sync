package com.jssdevops.weightsync.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.res.stringResource
import com.jssdevops.weightsync.R

/** Explains the weight permission. Health Connect links here from its permission screens. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                ScreenColumn {
                    TitleBlock(stringResource(R.string.privacy_title), stringResource(R.string.privacy_text))
                    PushDown()
                    PrimaryButton(stringResource(R.string.close), ::finish)
                }
            }
        }
    }
}
