package com.smartglasses.app

import android.content.SharedPreferences
import java.lang.reflect.Proxy

/** SharedPreferences over a map: enough for AppSettings. */
fun fakePrefs(store: MutableMap<String, Any?>): SharedPreferences {
    lateinit var editor: SharedPreferences.Editor
    editor = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, m, args ->
        when {
            m.name.startsWith("put") -> { store[args[0] as String] = args[1]; editor }
            m.name == "apply" -> null
            else -> error(m.name)
        }
    } as SharedPreferences.Editor
    return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, args ->
        when {
            m.name == "edit" -> editor
            m.name.startsWith("get") -> store[args[0] as String] ?: args[1]
            else -> error(m.name)
        }
    } as SharedPreferences
}
