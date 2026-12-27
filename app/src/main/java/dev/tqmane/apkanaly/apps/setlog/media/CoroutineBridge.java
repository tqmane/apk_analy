package dev.tqmane.apkanaly.apps.setlog.media;

import android.util.Log;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogSymbols;
import dev.tqmane.apkanaly.apps.setlog.util.Reflection;

/** Calls the APK's Kotlin suspend media loader from Java and waits for its File result. */
public final class CoroutineBridge {
    private static final String TAG = "SetlogCoroutine";

    private CoroutineBridge() {
    }

    public static File awaitFile(Object repository, SetlogSymbols symbols,
                                 Object conversation, Object message, Object media,
                                 long timeoutMs) throws Throwable {
        if (repository == null || symbols == null || !symbols.hasMediaPipeline()) {
            return null;
        }
        Class<?> continuationClass = symbols.g91Class;
        Class<?> contextClass = symbols.tc1Class;
        if (continuationClass == null || !continuationClass.isInterface()
                || contextClass == null || !contextClass.isInterface()) {
            return null;
        }
        ResumeState state = new ResumeState();
        Object emptyContext = Proxy.newProxyInstance(
                contextClass.getClassLoader(),
                new Class<?>[]{contextClass},
                new ContextHandler(contextClass));
        Object continuation = Proxy.newProxyInstance(
                continuationClass.getClassLoader(),
                new Class<?>[]{continuationClass},
                new ContinuationHandler(emptyContext, state));

        Object result = Reflection.invoke(symbols.y51DownloadMethod, repository,
                conversation, message, media, continuation);
        if (result instanceof File) {
            return (File) result;
        }
        if (result == null) {
            return null;
        }
        Throwable immediateFailure = failureFrom(result);
        if (immediateFailure != null) {
            throw immediateFailure;
        }
        File immediateFile = fileFrom(result, 0);
        if (immediateFile != null) {
            return immediateFile;
        }

        if (!state.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            throw new TimeoutException("Timed out waiting for media download");
        }
        if (state.failure != null) {
            throw state.failure;
        }
        Throwable failure = failureFrom(state.value);
        if (failure != null) {
            throw failure;
        }
        return fileFrom(state.value, 0);
    }

    private static final class ResumeState {
        final CountDownLatch latch = new CountDownLatch(1);
        volatile Object value;
        volatile Throwable failure;
    }

    private static final class ContinuationHandler implements InvocationHandler {
        private final Object emptyContext;
        private final ResumeState state;

        ContinuationHandler(Object emptyContext, ResumeState state) {
            this.emptyContext = emptyContext;
            this.state = state;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if (method.getDeclaringClass() == Object.class) {
                return objectMethod(proxy, method, args);
            }
            if (method.getParameterCount() == 0) {
                return emptyContext;
            }
            if (method.getParameterCount() == 1) {
                Object value = args != null && args.length > 0 ? args[0] : null;
                if (value instanceof Throwable) {
                    state.failure = (Throwable) value;
                }
                state.value = value;
                state.latch.countDown();
                return null;
            }
            return Reflection.defaultValue(method.getReturnType());
        }
    }

    private static final class ContextHandler implements InvocationHandler {
        private final Class<?> contextClass;

        ContextHandler(Class<?> contextClass) {
            this.contextClass = contextClass;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            if (method.getDeclaringClass() == Object.class) {
                return objectMethod(proxy, method, args);
            }
            Class<?> returnType = method.getReturnType();
            int parameterCount = method.getParameterCount();
            if (parameterCount == 0) {
                return Reflection.defaultValue(returnType);
            }
            Object first = args != null && args.length > 0 ? args[0] : null;
            if (parameterCount == 1) {
                if (first != null && contextClass.isInstance(first)) {
                    return first;
                }
                if (returnType == contextClass) {
                    return proxy;
                }
                return Reflection.defaultValue(returnType);
            }
            if (parameterCount == 2) {
                return first;
            }
            return Reflection.defaultValue(returnType);
        }
    }

    private static Object objectMethod(Object proxy, Method method, Object[] args) {
        String name = method.getName();
        if ("toString".equals(name)) {
            return "SetlogCoroutine";
        }
        if ("hashCode".equals(name)) {
            return System.identityHashCode(proxy);
        }
        if ("equals".equals(name)) {
            return args != null && args.length > 0 && proxy == args[0];
        }
        return null;
    }

    private static Throwable failureFrom(Object value) {
        return failureFrom(value, 0);
    }

    private static Throwable failureFrom(Object value, int depth) {
        if (value == null || depth > 2) {
            return null;
        }
        if (value instanceof Throwable) {
            return (Throwable) value;
        }
        if (value instanceof File || value instanceof String) {
            return null;
        }
        for (Field field : value.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            Object nested = Reflection.get(field, value);
            if (nested instanceof Throwable) {
                return (Throwable) nested;
            }
            if (nested != null && nested != value) {
                Throwable failure = failureFrom(nested, depth + 1);
                if (failure != null) {
                    return failure;
                }
            }
        }
        return null;
    }

    private static File fileFrom(Object value, int depth) {
        if (value == null || depth > 2) {
            return null;
        }
        if (value instanceof File) {
            return (File) value;
        }
        if (value instanceof Throwable || value instanceof String) {
            return null;
        }
        for (Field field : value.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            Object nested = Reflection.get(field, value);
            if (nested instanceof File) {
                return (File) nested;
            }
            if (nested != null && nested != value) {
                File found = fileFrom(nested, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
