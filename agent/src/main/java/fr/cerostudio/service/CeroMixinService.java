package fr.cerostudio.service;

import fr.cerostudio.RemappingClassLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.launch.platform.container.IContainerHandle;
import org.spongepowered.asm.logging.ILogger;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.service.*;
import org.spongepowered.asm.util.ReEntranceLock;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Collection;
import java.util.Collections;

public class CeroMixinService implements IMixinService, IClassProvider, IClassBytecodeProvider,
        ITransformerProvider, IClassTracker, IMixinAuditTrail {

    private static volatile RemappingClassLoader gameClassLoader;

    /** Must be called before Mixin starts: classes can then be read from any thread. */
    public static void bind(RemappingClassLoader classLoader) {
        gameClassLoader = classLoader;
    }

    private final ReEntranceLock lock = new ReEntranceLock(1);

    public CeroMixinService() {}

    @Override public String getName() { return "Cero ClassLoader Service"; }
    @Override public boolean isValid() { return true; }
    @Override public void prepare() {}
    @Override public MixinEnvironment.Phase getInitialPhase() { return MixinEnvironment.Phase.DEFAULT; }

    private org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory transformerFactory;
    private org.spongepowered.asm.mixin.transformer.IMixinTransformer transformer;

    @Override
    public void offer(IMixinInternal internal) {
        if (internal instanceof org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory) {
            this.transformerFactory = (org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory) internal;
        }
    }

    public org.spongepowered.asm.mixin.transformer.IMixinTransformer getTransformer() {
        if (transformer == null && transformerFactory != null) {
            try {
                transformer = transformerFactory.createTransformer();
            } catch (org.spongepowered.asm.launch.MixinInitialisationError e) {
                e.printStackTrace();
            }
        }
        return transformer;
    }

    @Override public void init() {}
    @Override public void beginPhase() {}
    @Override public void checkEnv(Object bootSource) {}
    @Override public ReEntranceLock getReEntranceLock() { return lock; }
    @Override public IClassProvider getClassProvider() { return this; }
    @Override public IClassBytecodeProvider getBytecodeProvider() { return this; }
    @Override public ITransformerProvider getTransformerProvider() { return this; }
    @Override public IClassTracker getClassTracker() { return this; }
    @Override public IMixinAuditTrail getAuditTrail() { return this; }
    @Override public IFeatureValidator getFeatureValidator() { return IFeatureValidator.ALLOW_ALL; }
    @Override public IAdviceProvider getAdviceProvider() { return IAdviceProvider.GENERIC; }
    @Override public Collection<String> getPlatformAgents() { return Collections.emptyList(); }
    private final IContainerHandle primaryContainer = new org.spongepowered.asm.launch.platform.container.ContainerHandleVirtual("CeroClient");

    @Override public IContainerHandle getPrimaryContainer() { return primaryContainer; }
    @Override public Collection<IContainerHandle> getMixinContainers() { return Collections.emptyList(); }
    @Override public String getSideName() { return "CLIENT"; }
    @Override public MixinEnvironment.CompatibilityLevel getMinCompatibilityLevel() { return MixinEnvironment.CompatibilityLevel.JAVA_8; }
    @Override public MixinEnvironment.CompatibilityLevel getMaxCompatibilityLevel() { return MixinEnvironment.CompatibilityLevel.JAVA_25; }
    @Override
    public ILogger getLogger(String name) {
        return new CeroMixinLogger(name);
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        return getClassLoader().getResourceAsStream(name);
    }

    private static ClassLoader getClassLoader() {
        ClassLoader bound = gameClassLoader;
        return bound != null ? bound : CeroMixinService.class.getClassLoader();
    }

    @Override
    public URL[] getClassPath() {
        return new URL[0];
    }

    @Override
    public Class<?> findClass(String name) throws ClassNotFoundException {
        return Class.forName(name, true, getClassLoader());
    }

    @Override
    public Class<?> findClass(String name, boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, getClassLoader());
    }

    @Override
    public Class<?> findAgentClass(String name, boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, getClassLoader());
    }

    @Override
    public ClassNode getClassNode(String name) throws ClassNotFoundException, IOException {
        return getClassNode(name, true, 0);
    }

    @Override
    public ClassNode getClassNode(String name, boolean runTransformers) throws ClassNotFoundException, IOException {
        return getClassNode(name, runTransformers, 0);
    }

    @Override
    public ClassNode getClassNode(String name, boolean runTransformers, int flags) throws ClassNotFoundException, IOException {
        RemappingClassLoader classLoader = gameClassLoader;
        if (classLoader == null) {
            throw new ClassNotFoundException("RemappingClassLoader non initialisé : " + name);
        }
        byte[] bytes = classLoader.readResourceBytes(name.replace('.', '/') + ".class");
        if (bytes == null) throw new ClassNotFoundException(name);
        ClassNode node = new ClassNode();
        new org.objectweb.asm.ClassReader(bytes).accept(node, flags);
        return node;
    }

    @Override
    public Collection<ITransformer> getTransformers() {
        return Collections.emptyList();
    }

    @Override
    public Collection<ITransformer> getDelegatedTransformers() {
        return Collections.emptyList();
    }

    @Override
    public void addTransformerExclusion(String name) {
    }

    @Override
    public void registerInvalidClass(String className) {
    }

    @Override
    public boolean isClassLoaded(String className) {
        return false;
    }

    @Override
    public String getClassRestrictions(String className) {
        return "";
    }

    @Override
    public void onApply(String className, String mixinName) {  }

    @Override
    public void onPostProcess(String className) {  }

    @Override
    public void onGenerate(String className, String proxyName) {  }
}