package com.kamispeed.container

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.Toast

abstract class StubActivityBase : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.w("Kami-Stub", "stub activity opened directly: ${javaClass.name} -> ${intent?.component}")
        Toast.makeText(this, "Container restore failed, check logcat (Kami-*)", Toast.LENGTH_SHORT).show()
        finish()
    }
}

class StubActivity0 : StubActivityBase()
class StubActivity1 : StubActivityBase()
class StubActivity2 : StubActivityBase()
class StubActivity3 : StubActivityBase()
class StubActivity4 : StubActivityBase()
class StubActivity5 : StubActivityBase()
class StubActivity6 : StubActivityBase()
class StubActivity7 : StubActivityBase()
class StubActivity8 : StubActivityBase()
class StubActivity9 : StubActivityBase()
class StubActivity10 : StubActivityBase()
class StubActivity11 : StubActivityBase()
class StubActivity12 : StubActivityBase()
class StubActivity13 : StubActivityBase()
class StubActivity14 : StubActivityBase()
class StubActivity15 : StubActivityBase()
