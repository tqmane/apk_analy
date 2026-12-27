package dev.tqmane.apkanaly.apps.setlog.symbols;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.ClassDataList;
import org.luckypray.dexkit.result.FieldData;
import org.luckypray.dexkit.result.MethodData;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import dev.tqmane.apkanaly.apps.setlog.util.Reflection;

/** Resolves obfuscated APK symbols from stable strings and structural characteristics with DexKit. */
public final class SetlogResolver {
    private static final String TAG = "SetlogResolver";
    private static final String MEDIA_PATH_ANCHOR = "Missing media path for ";
    private static final String MESSAGE_VIEWER_ANCHOR = "message_saves_on_screenshot";
    private static final String CAMERA_ANCHOR = "collection_camera_result";
    private static final String MEDIA_VIEWER_ANCHOR = "media_viewer_payload_key";

    private SetlogResolver() {
    }

    public static boolean verifyDexKit(DexKitBridge bridge) {
        if (bridge == null || bridge.getDexNum() <= 0) {
            return false;
        }
        boolean mediaPipeline = !bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(MEDIA_PATH_ANCHOR))).isEmpty();
        boolean messageViewer = !bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(MESSAGE_VIEWER_ANCHOR))).isEmpty();
        boolean camera = !bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(CAMERA_ANCHOR))).isEmpty();
        boolean mediaViewer = !bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(MEDIA_VIEWER_ANCHOR))).isEmpty();
        Log.i(TAG, "DexKit verifyDexKit: mediaPipeline=" + mediaPipeline
                + " messageViewer=" + messageViewer
                + " camera=" + camera
                + " mediaViewer=" + mediaViewer);
        return mediaPipeline && messageViewer && camera && mediaViewer;
    }

    public static SetlogSymbols resolve(ClassLoader classLoader) {
        SetlogSymbols symbols = new SetlogSymbols(classLoader);
        try (DexKitBridge bridge = DexKitBridge.create(classLoader, true)) {
            resolveMediaPipeline(bridge, classLoader, symbols);
            resolveMediaGraph(bridge, classLoader, symbols);
            resolveMessageViewer(bridge, classLoader, symbols);
            resolveCamera(bridge, classLoader, symbols);
            resolveMediaViewer(bridge, classLoader, symbols);
        } catch (Throwable throwable) {
            Log.e(TAG, "DexKit symbol resolution failed", throwable);
        }
        resolvePhoneWindow(classLoader, symbols);
        Log.i(TAG, "Resolved mediaPipeline=" + symbols.hasMediaPipeline()
                + " graph=" + symbols.hasMediaGraph()
                + " messageViewer=" + symbols.hasMessageViewer()
                + " camera=" + symbols.hasCamera()
                + " mediaViewer=" + symbols.hasMediaViewer()
                + " phoneWindow=" + (symbols.phoneWindowAddFlagsMethod != null));
        return symbols;
    }

    private static void resolveMediaPipeline(DexKitBridge bridge, ClassLoader classLoader,
                                             SetlogSymbols symbols) {
        ClassDataList classes = bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(MEDIA_PATH_ANCHOR)));
        ClassData y51Data = null;
        MethodData downloadData = null;
        for (ClassData candidate : classes) {
            for (MethodData method : candidate.getMethods()) {
                if (method.getParamCount() == 4
                        && usesString(method, MEDIA_PATH_ANCHOR)
                        && isTypeName(method.getReturnTypeName(), "java.lang.Object", "Ljava/lang/Object;")) {
                    y51Data = candidate;
                    downloadData = method;
                    break;
                }
            }
            if (y51Data != null) {
                break;
            }
        }
        if (y51Data == null || downloadData == null) {
            Log.w(TAG, "Unable to resolve the media download pipeline");
            return;
        }
        try {
            symbols.y51Class = y51Data.getInstance(classLoader);
            symbols.y51DownloadMethod = downloadData.getMethodInstance(classLoader);
            symbols.y51DownloadMethod.setAccessible(true);
            List<ClassData> params = downloadData.getParamTypes();
            if (params.size() == 4) {
                symbols.n91Class = params.get(0).getInstance(classLoader);
                symbols.ew3Class = params.get(1).getInstance(classLoader);
                symbols.jw3Class = params.get(2).getInstance(classLoader);
                symbols.g91Class = params.get(3).getInstance(classLoader);
                symbols.tc1Class = resolveCoroutineContextType(symbols.g91Class);
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to load media pipeline classes", throwable);
        }
    }

    private static void resolveMediaGraph(DexKitBridge bridge, ClassLoader classLoader,
                                          SetlogSymbols symbols) {
        ClassData uu0Data = null;
        ClassDataList concurrentClasses = bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().addFieldForType("java.util.concurrent.ConcurrentHashMap")));
        if (concurrentClasses.isEmpty()) {
            concurrentClasses = bridge.findClass(FindClass.create());
        }
        for (ClassData candidate : concurrentClasses) {
            if (countFieldsOfType(candidate, "java.util.concurrent.ConcurrentHashMap",
                    "Ljava/util/concurrent/ConcurrentHashMap;") == 3
                    && hasFieldOfType(candidate, "java.io.File", "Ljava/io/File;")) {
                uu0Data = candidate;
                break;
            }
        }
        if (uu0Data == null) {
            Log.w(TAG, "Unable to resolve media cache class");
            return;
        }
        try {
            symbols.uu0Class = uu0Data.getInstance(classLoader);
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to load media cache class", throwable);
            return;
        }

        ClassData graphData = null;
        MethodData graphMethodData = null;
        ClassDataList contextClasses = bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create()
                        .addFieldForType("android.content.Context")
                        .addFieldForType("android.content.SharedPreferences")));
        if (contextClasses.isEmpty()) {
            contextClasses = bridge.findClass(FindClass.create());
        }
        for (ClassData candidate : contextClasses) {
            for (MethodData method : candidate.getMethods()) {
                if (method.getParamCount() == 0 && sameClass(method.getReturnTypeName(), uu0Data)) {
                    if (graphData == null || hasFieldOfType(candidate, "android.content.SharedPreferences",
                            "Landroid/content/SharedPreferences;")) {
                        graphData = candidate;
                        graphMethodData = method;
                    }
                }
            }
        }
        if (graphData != null && graphMethodData != null) {
            try {
                symbols.graphClass = graphData.getInstance(classLoader);
                symbols.graphToUu0Method = graphMethodData.getMethodInstance(classLoader);
                symbols.graphToUu0Method.setAccessible(true);
            } catch (Throwable throwable) {
                Log.w(TAG, "Unable to load application graph", throwable);
            }
        }

        if (symbols.y51Class == null) {
            return;
        }
        for (FieldData field : uu0Data.getFields()) {
            ClassData fieldType = field.getType();
            if (fieldType == null) {
                continue;
            }
            for (FieldData nested : fieldType.getFields()) {
                if (sameClass(nested, symbols.y51Class)) {
                    try {
                        symbols.uu0ToZs1Field = field.getFieldInstance(classLoader);
                        symbols.zs1ToY51Field = nested.getFieldInstance(classLoader);
                        symbols.uu0ToZs1Field.setAccessible(true);
                        symbols.zs1ToY51Field.setAccessible(true);
                    } catch (Throwable throwable) {
                        Log.w(TAG, "Unable to load media graph fields", throwable);
                    }
                    return;
                }
            }
        }
    }

    private static void resolveMessageViewer(DexKitBridge bridge, ClassLoader classLoader,
                                             SetlogSymbols symbols) {
        if (symbols.n91Class == null || symbols.ew3Class == null) {
            return;
        }
        ClassData bw3Data = null;
        ClassDataList candidates = bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(MESSAGE_VIEWER_ANCHOR)));
        for (ClassData candidate : candidates) {
            if (hasFieldOfType(candidate, symbols.n91Class) && hasMethodReturning(candidate, symbols.ew3Class)) {
                bw3Data = candidate;
                break;
            }
        }
        if (bw3Data == null) {
            Log.w(TAG, "Unable to resolve message viewer");
            return;
        }
        try {
            symbols.bw3Class = bw3Data.getInstance(classLoader);
            for (FieldData field : bw3Data.getFields()) {
                if (sameClass(field, symbols.n91Class)) {
                    symbols.bw3ConversationField = field.getFieldInstance(classLoader);
                    symbols.bw3ConversationField.setAccessible(true);
                    break;
                }
            }
            List<Method> currentMessageMethods = new ArrayList<>();
            for (MethodData method : bw3Data.getMethods()) {
                if (method.getParamCount() == 0 && sameClass(method.getReturnTypeName(), symbols.ew3Class)) {
                    currentMessageMethods.add(method.getMethodInstance(classLoader));
                }
                if (symbols.bw3OnViewCreatedMethod == null
                        && method.getParamCount() == 2
                        && paramIs(method, 0, View.class)
                        && paramIs(method, 1, Bundle.class)
                        && isVoid(method.getReturnTypeName())) {
                    symbols.bw3OnViewCreatedMethod = method.getMethodInstance(classLoader);
                }
            }
            symbols.bw3CurrentMessageMethods = currentMessageMethods;
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to load message viewer symbols", throwable);
        }

        ClassDataList bw3References = bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().addFieldForType(bw3Data.getName())));
        if (bw3References.isEmpty()) {
            bw3References = bridge.findClass(FindClass.create()
                    .matcher(ClassMatcher.create().addInterface("android.view.View$OnClickListener")));
        }
        for (ClassData candidate : bw3References) {
            FieldData bw3Field = null;
            MethodData clickMethod = null;
            for (FieldData field : candidate.getFields()) {
                if (sameClass(field, bw3Data)) {
                    bw3Field = field;
                    break;
                }
            }
            for (MethodData method : candidate.getMethods()) {
                if (method.getParamCount() == 1
                        && paramIs(method, 0, View.class)
                        && isVoid(method.getReturnTypeName())) {
                    clickMethod = method;
                    break;
                }
            }
            if (bw3Field == null || clickMethod == null) {
                continue;
            }
            try {
                Class<?> candidateClass = candidate.getInstance(classLoader);
                if (View.OnClickListener.class.isAssignableFrom(candidateClass)) {
                    symbols.rv3Class = candidateClass;
                    symbols.rv3Bw3Field = bw3Field.getFieldInstance(classLoader);
                    symbols.rv3OnClickMethod = clickMethod.getMethodInstance(classLoader);
                    symbols.rv3Bw3Field.setAccessible(true);
                    symbols.rv3OnClickMethod.setAccessible(true);
                    break;
                }
            } catch (Throwable ignored) {
            }
        }

        try {
            Class<?> footerClass = Class.forName(
                    "com.newchat.setlog.feature.message.MessageFooterView", false, classLoader);
            Method getSaveButton = Reflection.findMethod(footerClass, "getSaveButton");
            if (getSaveButton != null) {
                symbols.messageFooterViewClass = footerClass;
                symbols.messageFooterGetSaveButtonMethod = getSaveButton;
            }
        } catch (Throwable ignored) {
        }
    }

    private static void resolveCamera(DexKitBridge bridge, ClassLoader classLoader,
                                      SetlogSymbols symbols) {
        ClassDataList candidates = bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(CAMERA_ANCHOR)));
        ClassData cameraData = null;
        MethodData submitData = null;
        ClassData resultData = null;
        int bestScore = -1;
        for (ClassData candidate : candidates) {
            for (MethodData method : candidate.getMethods()) {
                if (method.getParamCount() != 1 || (method.getModifiers() & Modifier.STATIC) != 0) {
                    continue;
                }
                ClassData parameter = method.getParamTypes().get(0);
                if (sameClass(parameter.getName(), candidate)
                        || sameClass(parameter.getDescriptor(), candidate)) {
                    continue;
                }
                if (!hasFieldOfType(parameter, "android.net.Uri", "Landroid/net/Uri;")
                        || !hasFieldOfType(parameter, "long", "J")) {
                    continue;
                }
                int score = candidate.getFieldCount() + candidate.getMethodCount();
                if (score > bestScore) {
                    bestScore = score;
                    cameraData = candidate;
                    submitData = method;
                    resultData = parameter;
                }
            }
        }
        if (cameraData == null || submitData == null || resultData == null) {
            Log.w(TAG, "Unable to resolve camera fragment");
            return;
        }
        try {
            symbols.cameraClass = cameraData.getInstance(classLoader);
            symbols.cameraSubmitResultMethod = submitData.getMethodInstance(classLoader);
            symbols.cameraSubmitResultMethod.setAccessible(true);
            symbols.cameraResultClass = resultData.getInstance(classLoader);
            symbols.cameraResultCtor = findCameraResultConstructor(symbols.cameraResultClass);
            for (MethodData method : cameraData.getMethods()) {
                if (method.getParamCount() == 2
                        && paramIs(method, 0, View.class)
                        && paramIs(method, 1, Bundle.class)
                        && isVoid(method.getReturnTypeName())) {
                    symbols.cameraOnViewCreatedMethod = method.getMethodInstance(classLoader);
                    symbols.cameraOnViewCreatedMethod.setAccessible(true);
                    break;
                }
            }
            Class<?> base = symbols.cameraClass.getSuperclass();
            while (base != null) {
                Method onResult = findMethodByParams(base, int.class, int.class, Intent.class);
                Method startForResult = findMethodByParams(base, Intent.class, int.class);
                if (onResult != null && startForResult != null) {
                    symbols.fragmentBaseClass = base;
                    symbols.fragmentOnActivityResultMethod = onResult;
                    symbols.fragmentStartActivityForResultMethod = startForResult;
                    break;
                }
                base = base.getSuperclass();
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to load camera symbols", throwable);
        }
    }

    private static void resolveMediaViewer(DexKitBridge bridge, ClassLoader classLoader,
                                           SetlogSymbols symbols) {
        if (symbols.n91Class == null || symbols.y51Class == null) {
            return;
        }
        ClassDataList candidates = bridge.findClass(FindClass.create()
                .matcher(ClassMatcher.create().usingStrings(MEDIA_VIEWER_ANCHOR)));
        for (ClassData candidate : candidates) {
            boolean hasConversation = false;
            boolean hasY51Field = false;
            boolean hasIndex = false;
            boolean hasList = false;
            for (FieldData field : candidate.getFields()) {
                if (sameClass(field, symbols.n91Class)) {
                    hasConversation = true;
                }
                if (sameClass(field, symbols.y51Class)) {
                    hasY51Field = true;
                }
                if (isPrimitive(field, "int", "I")) {
                    hasIndex = true;
                }
                if (isTypeName(field.getTypeName(), "java.util.List", "Ljava/util/List;")) {
                    hasList = true;
                }
            }
            if (!(hasConversation && hasY51Field && hasIndex && hasList)) {
                continue;
            }
            try {
                symbols.mediaViewerClass = candidate.getInstance(classLoader);
                List<Field> listFields = new ArrayList<>();
                for (FieldData field : candidate.getFields()) {
                    if (sameClass(field, symbols.n91Class)) {
                        symbols.mediaViewerN91Field = field.getFieldInstance(classLoader);
                    } else if (isPrimitive(field, "int", "I")) {
                        symbols.mediaViewerIndexField = field.getFieldInstance(classLoader);
                    } else if (isTypeName(field.getTypeName(), "java.util.List", "Ljava/util/List;")) {
                        listFields.add(field.getFieldInstance(classLoader));
                    }
                }
                symbols.mediaViewerListFields = listFields;
                if (symbols.mediaViewerN91Field != null) {
                    symbols.mediaViewerN91Field.setAccessible(true);
                }
                if (symbols.mediaViewerIndexField != null) {
                    symbols.mediaViewerIndexField.setAccessible(true);
                }
                for (MethodData method : candidate.getMethods()) {
                    if (method.getParamCount() == 2
                            && paramIs(method, 0, View.class)
                            && paramIs(method, 1, Bundle.class)
                            && isVoid(method.getReturnTypeName())) {
                        symbols.mediaViewerOnViewCreatedMethod = method.getMethodInstance(classLoader);
                        symbols.mediaViewerOnViewCreatedMethod.setAccessible(true);
                        break;
                    }
                }
                return;
            } catch (Throwable throwable) {
                Log.w(TAG, "Unable to load media viewer symbols", throwable);
            }
        }
    }

    @SuppressLint("PrivateApi")
    private static void resolvePhoneWindow(ClassLoader classLoader, SetlogSymbols symbols) {
        try {
            Class<?> phoneWindow;
            try {
                phoneWindow = Class.forName("com.android.internal.policy.PhoneWindow", false, classLoader);
            } catch (Throwable ignored) {
                phoneWindow = Class.forName("com.android.internal.policy.PhoneWindow");
            }
            Method addFlags = Reflection.findMethod(phoneWindow, "addFlags", int.class);
            Method setFlags = Reflection.findMethod(phoneWindow, "setFlags", int.class, int.class);
            if (addFlags != null && setFlags != null) {
                symbols.phoneWindowClass = phoneWindow;
                symbols.phoneWindowAddFlagsMethod = addFlags;
                symbols.phoneWindowSetFlagsMethod = setFlags;
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to resolve PhoneWindow", throwable);
        }
    }

    private static Class<?> resolveCoroutineContextType(Class<?> continuationClass) {
        for (Method method : continuationClass.getDeclaredMethods()) {
            if (method.getParameterCount() == 0
                    && method.getReturnType() != void.class
                    && method.getReturnType().isInterface()) {
                return method.getReturnType();
            }
        }
        return null;
    }

    private static Constructor<?> findCameraResultConstructor(Class<?> resultClass) {
        Constructor<?> fallback = null;
        for (Constructor<?> constructor : resultClass.getDeclaredConstructors()) {
            Class<?>[] params = constructor.getParameterTypes();
            if (params.length == 11) {
                if (fallback == null) {
                    fallback = constructor;
                }
                if (params[0] == Uri.class
                        && params[1] == String.class
                        && params[2] == long.class
                        && params[3] == int.class
                        && params[4] == int.class
                        && params[5] == int.class
                        && params[6] == boolean.class
                        && params[7] == Long.class
                        && params[8] == Integer.class
                        && params[9] == String.class
                        && params[10] == String.class) {
                    constructor.setAccessible(true);
                    return constructor;
                }
            }
        }
        if (fallback != null) {
            fallback.setAccessible(true);
        }
        return fallback;
    }

    private static Method findMethodByParams(Class<?> type, Class<?>... params) {
        Class<?> current = type;
        while (current != null) {
            for (Method method : current.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers())
                        && Arrays.equals(method.getParameterTypes(), params)) {
                    method.setAccessible(true);
                    return method;
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private static boolean usesString(MethodData method, String value) {
        List<String> strings = method.getUsingStrings();
        return strings != null && strings.contains(value);
    }

    private static boolean hasFieldOfType(ClassData classData, String javaName, String descriptor) {
        for (FieldData field : classData.getFields()) {
            if (fieldIs(field, javaName, descriptor)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasFieldOfType(ClassData classData, Class<?> type) {
        return hasFieldOfType(classData, type.getName(), descriptor(type));
    }

    private static boolean hasMethodReturning(ClassData classData, Class<?> type) {
        for (MethodData method : classData.getMethods()) {
            if (method.getParamCount() == 0 && sameClass(method.getReturnTypeName(), type)) {
                return true;
            }
        }
        return false;
    }

    private static int countFieldsOfType(ClassData classData, String javaName, String descriptor) {
        int count = 0;
        for (FieldData field : classData.getFields()) {
            if (fieldIs(field, javaName, descriptor)) {
                count++;
            }
        }
        return count;
    }

    private static boolean fieldIs(FieldData field, String javaName, String descriptor) {
        if (isTypeName(field.getTypeName(), javaName, descriptor)
                || isTypeName(field.getTypeSign(), javaName, descriptor)) {
            return true;
        }
        ClassData type = field.getType();
        return type != null
                && (javaName.equals(type.getName()) || descriptor.equals(type.getDescriptor()));
    }

    private static boolean isPrimitive(FieldData field, String javaName, String descriptor) {
        return isTypeName(field.getTypeName(), javaName, descriptor)
                || isTypeName(field.getTypeSign(), javaName, descriptor);
    }

    private static boolean sameClass(FieldData field, ClassData classData) {
        return fieldIs(field, classData.getName(), classData.getDescriptor());
    }

    private static boolean sameClass(FieldData field, Class<?> type) {
        return fieldIs(field, type.getName(), descriptor(type));
    }

    private static boolean sameClass(String typeName, ClassData classData) {
        return isTypeName(typeName, classData.getName(), classData.getDescriptor());
    }

    private static boolean sameClass(String typeName, Class<?> type) {
        return isTypeName(typeName, type.getName(), descriptor(type));
    }

    private static boolean isTypeName(String actual, String javaName, String descriptor) {
        return actual != null && (actual.equals(javaName) || actual.equals(descriptor));
    }

    private static boolean isVoid(String typeName) {
        return "void".equals(typeName) || "V".equals(typeName);
    }

    private static boolean paramIs(MethodData method, int index, Class<?> type) {
        List<ClassData> params = method.getParamTypes();
        if (params == null || index < 0 || index >= params.size()) {
            return false;
        }
        ClassData parameter = params.get(index);
        return sameClass(parameter.getName(), type) || sameClass(parameter.getDescriptor(), type);
    }

    private static String descriptor(Class<?> type) {
        if (type == void.class) {
            return "V";
        }
        if (type == boolean.class) {
            return "Z";
        }
        if (type == byte.class) {
            return "B";
        }
        if (type == short.class) {
            return "S";
        }
        if (type == int.class) {
            return "I";
        }
        if (type == long.class) {
            return "J";
        }
        if (type == float.class) {
            return "F";
        }
        if (type == double.class) {
            return "D";
        }
        if (type == char.class) {
            return "C";
        }
        if (type.isArray()) {
            return type.getName().replace('.', '/');
        }
        return "L" + type.getName().replace('.', '/') + ";";
    }
}
