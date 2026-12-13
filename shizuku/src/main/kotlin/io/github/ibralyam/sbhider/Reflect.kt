package io.github.ibralyam.sbhider

import java.lang.reflect.Field
import java.lang.reflect.Method

/** Small reflection helpers. Every function fails safe: a missing member returns null. */
internal object Reflect {

    fun classOrNull(loader: ClassLoader?, name: String): Class<*>? = try {
        Class.forName(name, false, loader ?: Reflect::class.java.classLoader)
    } catch (_: Throwable) {
        null
    }

    /** Array factory that keeps the element type as Class<*> (Kotlin arrays are invariant). */
    fun types(vararg types: Class<*>): Array<Class<*>> = arrayOf(*types)

    fun findField(start: Class<*>, vararg names: String): Field? {
        for (name in names) {
            var cls: Class<*>? = start
            while (cls != null) {
                try {
                    val field = cls.getDeclaredField(name)
                    field.isAccessible = true
                    return field
                } catch (_: Throwable) {
                    cls = cls.superclass
                }
            }
        }
        return null
    }

    fun getField(obj: Any, vararg names: String): Any? = try {
        findField(obj.javaClass, *names)?.get(obj)
    } catch (_: Throwable) {
        null
    }

    fun findNoArgMethod(start: Class<*>, vararg names: String): Method? {
        for (name in names) {
            var cls: Class<*>? = start
            while (cls != null) {
                val method = cls.declaredMethods.firstOrNull { it.name == name && it.parameterCount == 0 }
                if (method != null) {
                    method.isAccessible = true
                    return method
                }
                cls = cls.superclass
            }
        }
        return null
    }

    fun callNoArg(obj: Any, vararg names: String): Any? = try {
        findNoArgMethod(obj.javaClass, *names)?.invoke(obj)
    } catch (_: Throwable) {
        null
    }
}
