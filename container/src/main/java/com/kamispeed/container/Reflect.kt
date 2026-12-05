package com.kamispeed.container

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap

/**
 * Cached reflection utilities for Android framework hooking.
 */
object Reflect {

    private data class MemberKey(val cls: Class<*>, val name: String, val extra: Int = -1)

    private val fieldCache = ConcurrentHashMap<MemberKey, Field>()
    private val methodCache = ConcurrentHashMap<MemberKey, Method>()

    fun clsOrNull(name: String): Class<*>? = try {
        Class.forName(name)
    } catch (t: Throwable) {
        Diag.noteReflect("Class.forName($name)", t)
        null
    }

    fun findField(clazz: Class<*>, name: String): Field? {
        val key = MemberKey(clazz, name)
        fieldCache[key]?.let { return it }
        var c: Class<*>? = clazz
        while (c != null && c != Any::class.java) {
            try {
                val f = c.getDeclaredField(name)
                f.isAccessible = true
                fieldCache[key] = f
                return f
            } catch (_: NoSuchFieldException) {
                c = c.superclass
            }
        }
        return null
    }

    fun get(obj: Any?, name: String): Any? {
        if (obj == null) return null
        val f = findField(obj.javaClass, name) ?: return null
        return try {
            f.get(obj)
        } catch (t: Throwable) {
            Diag.noteReflect("get ${obj.javaClass.simpleName}.$name", t)
            null
        }
    }

    fun getStatic(clazz: Class<*>, name: String): Any? {
        val f = findField(clazz, name) ?: return null
        return try {
            f.get(null)
        } catch (t: Throwable) {
            Diag.noteReflect("getStatic ${clazz.simpleName}.$name", t)
            null
        }
    }

    fun set(obj: Any?, name: String, value: Any?): Boolean {
        if (obj == null) return false
        val f = findField(obj.javaClass, name) ?: return false
        return try {
            f.set(obj, value)
            true
        } catch (t: Throwable) {
            Diag.noteReflect("set ${obj.javaClass.simpleName}.$name", t)
            false
        }
    }

    fun setStatic(clazz: Class<*>, name: String, value: Any?): Boolean {
        val f = findField(clazz, name) ?: return false
        return try {
            f.set(null, value)
            true
        } catch (t: Throwable) {
            Diag.noteReflect("setStatic ${clazz.simpleName}.$name", t)
            false
        }
    }

    fun findMethodLoose(clazz: Class<*>, name: String, argCount: Int): Method? {
        val key = MemberKey(clazz, name, argCount)
        methodCache[key]?.let { return it }
        var c: Class<*>? = clazz
        while (c != null && c != Any::class.java) {
            for (m in c.declaredMethods) {
                if (m.name == name && m.parameterTypes.size == argCount) {
                    m.isAccessible = true
                    methodCache[key] = m
                    return m
                }
            }
            c = c.superclass
        }
        return null
    }

    fun call(obj: Any?, name: String, vararg args: Any?): Any? {
        if (obj == null) return null
        val m = findMethodLoose(obj.javaClass, name, args.size) ?: return null
        return try {
            m.invoke(obj, *args)
        } catch (t: Throwable) {
            Diag.noteReflect("call ${obj.javaClass.simpleName}.$name/${args.size}", t)
            null
        }
    }

    fun callStatic(clazz: Class<*>, name: String, vararg args: Any?): Any? {
        val m = findMethodLoose(clazz, name, args.size) ?: return null
        if (!Modifier.isStatic(m.modifiers)) {
            Diag.noteReflect("callStatic ${clazz.simpleName}.$name", IllegalStateException("Not static"))
            return null
        }
        return try {
            m.invoke(null, *args)
        } catch (t: Throwable) {
            Diag.noteReflect("callStatic ${clazz.simpleName}.$name/${args.size}", t)
            null
        }
    }
}
