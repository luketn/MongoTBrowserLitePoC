import java.io.*;
import java.net.*;
import java.util.*;
import java.util.jar.*;
import java.lang.reflect.*;

public class Launch {
    public static void main(String[] ignored) throws Throwable {
        File jar = new File("/tmp/program.jar");
        List<String> input = new ArrayList<>();
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                new FileInputStream("/tmp/options"), "UTF-8"))) {
            String line;
            while ((line = lines.readLine()) != null)
                input.add(new String(Base64.getDecoder().decode(line), "UTF-8"));
        }
        String name = input.remove(0);
        if (name.isEmpty()) {
            try (JarFile file = new JarFile(jar)) {
                Manifest manifest = file.getManifest();
                if (manifest != null) name = manifest.getMainAttributes().getValue("Main-Class");
            }
        }
        if (name == null || name.isEmpty())
            throw new IllegalArgumentException("Set the main class. This JAR has no Main-Class.");
        Thread thread = Thread.currentThread();
        ClassLoader parent = thread.getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toURI().toURL()}, parent)) {
            thread.setContextClassLoader(loader);
            System.out.println("Running " + name + " on " + System.getProperty("java.vm.name"));
            Method method = loader.loadClass(name).getMethod("main", String[].class);
            method.invoke(null, (Object) input.toArray(new String[0]));
        } catch (InvocationTargetException e) {
            throw e.getCause();
        } finally {
            thread.setContextClassLoader(parent);
        }
    }
}
