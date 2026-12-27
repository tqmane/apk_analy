package dev.tqmane.apkanaly.apps.setlog.util;

import android.content.Context;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Small reflection helpers used by hooks and dynamic symbol resolution. */
public final class Reflection {
    private Reflection() {
    }

    public static List<Field> allFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        Class<?> current = type;
        while (current != null && current != Object.class) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                fields.add(field);
            }
            current = current.getSuperclass();
        }
        return fields;
    }

    public static List<Field> fieldsOfType(Class<?> type, Class<?> fieldType) {
        List<Field> result = new ArrayList<>();
        for (Field field : allFields(type)) {
            if (field.getType() == fieldType) {
                result.add(field);
            }
        }
        return result;
    }

    public static Field fieldOfType(Class<?> type, Class<?> fieldType) {
        for (Field field : allFields(type)) {
            if (field.getType() == fieldType) {
                return field;
            }
        }
        return null;
    }

    public static Object get(Field field, Object target) {
        if (field == null || target == null) {
            return null;
        }
        try {
            field.setAccessible(true);
            return field.get(target);
        } catch (Throwable throwable) {
            return null;
        }
    }

    public static Method findMethod(Class<?> type, String name, Class<?>... params) {
        Class<?> current = type;
        while (current != null) {
            try {
                Method method = current.getDeclaredMethod(name, params);
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    public static Method findMethodByReturnType(Class<?> type, Class<?> returnType) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getParameterCount() == 0
                        && !Modifier.isStatic(method.getModifiers())
                        && method.getReturnType() == returnType) {
                    method.setAccessible(true);
                    return method;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    public static Object invoke(Method method, Object target, Object... args) throws Throwable {
        if (method == null) {
            return null;
        }
        try {
            method.setAccessible(true);
            return method.invoke(target, args);
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause();
            throw cause != null ? cause : exception;
        }
    }

    public static Object invokeNoArgReturning(Object target, Class<?> returnType) {
        if (target == null || returnType == null) {
            return null;
        }
        Class<?> current = target.getClass();
        while (current != null && current != Object.class) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getParameterCount() != 0 || Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                if (!returnType.isAssignableFrom(method.getReturnType())) {
                    continue;
                }
                try {
                    method.setAccessible(true);
                    Object value = method.invoke(target);
                    if (value != null) {
                        return value;
                    }
                } catch (Throwable ignored) {
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    public static Context findContext(Object fragment) {
        if (fragment == null) {
            return null;
        }
        Object value = invokeNoArgReturning(fragment, Context.class);
        return value instanceof Context ? (Context) value : null;
    }

    public static Throwable unwrap(Throwable throwable) {
        if (throwable instanceof InvocationTargetException) {
            Throwable cause = ((InvocationTargetException) throwable).getCause();
            if (cause != null) {
                return cause;
            }
        }
        return throwable;
    }

    public static Object defaultValue(Class<?> type) {
        if (type == void.class) {
            return null;
        }
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        if (type == char.class) {
            return '\0';
        }
        return null;
    }
}
