package dev.tqmane.apkanaly.apps.setlog.symbols;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

/** Resolved runtime handles for the target APK. Obfuscated names are never hardcoded. */
public final class SetlogSymbols {
    public final ClassLoader classLoader;

    public Class<?> y51Class;
    public Method y51DownloadMethod;
    public Class<?> n91Class;
    public Class<?> ew3Class;
    public Class<?> jw3Class;
    public Class<?> g91Class;
    public Class<?> tc1Class;

    public Class<?> uu0Class;
    public Class<?> graphClass;
    public Method graphToUu0Method;
    public Field uu0ToZs1Field;
    public Field zs1ToY51Field;

    public Class<?> bw3Class;
    public Field bw3ConversationField;
    public List<Method> bw3CurrentMessageMethods = Collections.emptyList();
    public Method bw3OnViewCreatedMethod;
    public Class<?> rv3Class;
    public Field rv3Bw3Field;
    public Method rv3OnClickMethod;
    public Class<?> messageFooterViewClass;
    public Method messageFooterGetSaveButtonMethod;

    public Class<?> cameraClass;
    public Method cameraOnViewCreatedMethod;
    public Method cameraSubmitResultMethod;
    public Class<?> cameraResultClass;
    public Constructor<?> cameraResultCtor;
    public Class<?> fragmentBaseClass;
    public Method fragmentOnActivityResultMethod;
    public Method fragmentStartActivityForResultMethod;

    public Class<?> mediaViewerClass;
    public Method mediaViewerOnViewCreatedMethod;
    public Field mediaViewerN91Field;
    public Field mediaViewerIndexField;
    public List<Field> mediaViewerListFields = Collections.emptyList();

    public Class<?> phoneWindowClass;
    public Method phoneWindowAddFlagsMethod;
    public Method phoneWindowSetFlagsMethod;

    public SetlogSymbols(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    public boolean hasMediaPipeline() {
        return y51Class != null && y51DownloadMethod != null
                && n91Class != null && ew3Class != null && jw3Class != null
                && g91Class != null && tc1Class != null;
    }

    public boolean hasMediaGraph() {
        return graphClass != null && graphToUu0Method != null
                && uu0ToZs1Field != null && zs1ToY51Field != null;
    }

    public boolean hasMessageViewer() {
        return bw3Class != null && bw3ConversationField != null
                && !bw3CurrentMessageMethods.isEmpty()
                && rv3Class != null && rv3Bw3Field != null && rv3OnClickMethod != null;
    }

    public boolean hasCamera() {
        return cameraClass != null && cameraOnViewCreatedMethod != null
                && cameraSubmitResultMethod != null && cameraResultCtor != null
                && fragmentBaseClass != null && fragmentOnActivityResultMethod != null
                && fragmentStartActivityForResultMethod != null;
    }

    public boolean hasMediaViewer() {
        return mediaViewerClass != null && mediaViewerOnViewCreatedMethod != null
                && mediaViewerN91Field != null && mediaViewerIndexField != null
                && !mediaViewerListFields.isEmpty();
    }
}
