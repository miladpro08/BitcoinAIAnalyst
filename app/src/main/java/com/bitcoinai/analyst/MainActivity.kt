package com.bitcoinai.analyst

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import com.bitcoinai.analyst.ui.AnalystRoot
import com.bitcoinai.analyst.ui.AnalystViewModelFactory

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as AnalystApp).container
        setContent {
            val factory = remember { AnalystViewModelFactory(container) }
            AnalystRoot(factory)
        }
    }
}
