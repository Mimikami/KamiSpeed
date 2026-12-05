package com.kamispeed.speedhack

enum class EngineMode(val code: Int) {
    NATIVE(0),
    NATIVE_JAVA(1),
    NATIVE_JAVA_H5(2);

    companion object {
        fun fromCode(code: Int): EngineMode =
            entries.firstOrNull { it.code == code } ?: NATIVE
    }
}
