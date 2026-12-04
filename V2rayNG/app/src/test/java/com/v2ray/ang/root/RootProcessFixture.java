package com.v2ray.ang.root;

import java.io.File;
import java.util.Arrays;

/** Standalone child JVM fixture; no shell, Android runtime or external tools needed. */
public final class RootProcessFixture {
    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "silent":
                Thread.sleep(10_000);
                break;
            case "inherited":
                String java = new File(new File(System.getProperty("java.home"), "bin"),
                        System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").getAbsolutePath();
                new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                        RootProcessFixture.class.getName(), "silent").inheritIO().start();
                System.out.println("complete");
                System.out.flush();
                break;
            case "large":
                byte[] chunk = new byte[4096];
                Arrays.fill(chunk, (byte) 'x');
                for (int i = 0; i < 256; i++) System.out.write(chunk);
                System.out.flush();
                break;
            case "failure":
                System.err.println("lock-unavailable");
                System.err.flush();
                System.exit(4);
                break;
            default:
                throw new IllegalArgumentException(args[0]);
        }
    }
}
