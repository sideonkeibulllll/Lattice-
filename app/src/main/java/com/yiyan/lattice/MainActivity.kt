package com.yiyan.lattice

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.yiyan.lattice.data.StartupTrace

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        StartupTrace.markStart(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LatticeApp()
        }
    }
}
