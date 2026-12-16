package com.leothefleo49.hushline.fixture

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/** Visible target for notification taps; shows which notification launched it. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tv = TextView(this).apply {
            text = "Hushline Fixture\n\nOpened by a notification tap.\n\nUse adb broadcasts with action com.leothefleo49.hushline.fixture.POST and --es preset <name> to post test notifications."
            textSize = 18f
            setPadding(64, 160, 64, 64)
        }
        setContentView(tv)
    }
}
