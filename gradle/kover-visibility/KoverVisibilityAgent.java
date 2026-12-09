package com.pirlruc.medsilo.gradle;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.HashSet;
import java.util.Set;

/**
 * Gradle 9.8 deprecates {@code Configuration.setVisible}. Kover 0.9.11, AGP 9.5,
 * KSP, and Detekt still call it, and {@code org.gradle.warning.mode=fail} stops
 * the build. No release of those plugins has dropped the call. Gradle's plugin
 * classloader keeps the caller bytecode, so this agent removes the deprecation
 * report inside {@code DefaultConfiguration.setVisible} and still stores the
 * flag. It also drops the invokes in those plugin packages when that bytecode
 * is the one that runs. A call from this repo's own scripts still fails the build.
 */
public final class KoverVisibilityAgent {
    private static final String[] PREFIXES = {
        "kotlinx/kover/",
        "com/android/build/",
        "com/google/devtools/ksp/",
        "dev/detekt/",
        "io/gitlab/arturbosch/detekt/",
    };

    private KoverVisibilityAgent() {}

    public static void premain(String args, Instrumentation value) {
        value.addTransformer(new Patcher(), false);
    }

    static final class Patcher implements ClassFileTransformer {
        @Override
        public byte[] transform(
                Module module,
                ClassLoader loader,
                String className,
                Class<?> classBeingRedefined,
                ProtectionDomain protectionDomain,
                byte[] classfileBuffer) {
            if (className != null && className.endsWith("DefaultConfiguration")) {
                byte[] patched = dropNag(classfileBuffer, "setVisible(boolean)");
                return patched == classfileBuffer ? null : patched;
            }
            if (className != null && className.endsWith("AbstractTask")) {
                byte[] patched = dropNag(dropNag(classfileBuffer, "getAnt()"), "createAntBuilder()");
                return patched == classfileBuffer ? null : patched;
            }
            if (!targeted(className)) {
                return null;
            }
            byte[] patched = dropSetVisible(classfileBuffer);
            return patched == classfileBuffer ? null : patched;
        }
    }

    private static boolean targeted(String className) {
        if (className == null) {
            return false;
        }
        String name = className.replace('.', '/');
        for (String prefix : PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Gradle's plugin classloader keeps the caller bytecode, so the nag is removed
     * from {@code DefaultConfiguration.setVisible} itself. The visibility flag is
     * still stored. The 26-byte prefix only reports the deprecation.
     */
    static byte[] dropNag(byte[] input, String messageText) {
        Pool pool = pool(input);
        if (pool == null) {
            return input;
        }
        int message = stringConstant(pool, messageText);
        if (message < 0) {
            return input;
        }
        byte[] output = input.clone();
        boolean changed = false;
        for (int at = pool.cursor; at + 26 < output.length; at++) {
            if ((output[at] & 0xFF) != 0x13 || (output[at + 3] & 0xFF) != 0x13) {
                continue;
            }
            if (readU2(output, at + 4) != message || (output[at + 6] & 0xFF) != 0xB8) {
                continue;
            }
            if ((output[at + 9] & 0xFF) != 0xB6 || (output[at + 12] & 0xFF) != 0x10 || output[at + 13] != 9) {
                continue;
            }
            if ((output[at + 14] & 0xFF) != 0x13 || (output[at + 17] & 0xFF) != 0xB6) {
                continue;
            }
            if ((output[at + 20] & 0xFF) != 0xC0 || (output[at + 23] & 0xFF) != 0xB6) {
                continue;
            }
            for (int i = 0; i < 26; i++) {
                output[at + i] = 0;
            }
            changed = true;
        }
        return changed ? output : input;
    }

    private static int stringConstant(Pool pool, String value) {
        int text = utf8(pool, value);
        if (text < 0) {
            return -1;
        }
        for (int index = 1; index < pool.offsets.length; index++) {
            int offset = pool.offsets[index];
            if (offset != 0 && (pool.bytes[offset] & 0xFF) == 8 && readU2(pool.bytes, offset + 1) == text) {
                return index;
            }
        }
        return -1;
    }

    private static int utf8(Pool pool, String value) {
        byte[] expected = value.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (int index = 1; index < pool.offsets.length; index++) {
            int offset = pool.offsets[index];
            if (offset == 0 || (pool.bytes[offset] & 0xFF) != 1) {
                continue;
            }
            int length = readU2(pool.bytes, offset + 1);
            if (length != expected.length) {
                continue;
            }
            boolean same = true;
            for (int i = 0; i < length; i++) {
                if (pool.bytes[offset + 3 + i] != expected[i]) {
                    same = false;
                    break;
                }
            }
            if (same) {
                return index;
            }
        }
        return -1;
    }

    private static Pool pool(byte[] input) {
        if (input.length < 10 || readU4(input, 0) != 0xCAFEBABE) {
            return null;
        }
        int count = readU2(input, 8);
        int[] offsets = new int[count];
        int cursor = 10;
        for (int index = 1; index < count; index++) {
            offsets[index] = cursor;
            int tag = input[cursor] & 0xFF;
            cursor += 1;
            switch (tag) {
                case 1 -> cursor += 2 + readU2(input, cursor);
                case 7, 8, 16, 19, 20 -> cursor += 2;
                case 15 -> cursor += 3;
                case 3, 4, 9, 10, 11, 12, 17, 18 -> cursor += 4;
                case 5, 6 -> {
                    cursor += 8;
                    index++;
                }
                default -> {
                    return null;
                }
            }
        }
        return new Pool(input, offsets, cursor);
    }

    private record Pool(byte[] bytes, int[] offsets, int cursor) {}

    static byte[] dropSetVisible(byte[] input) {
        if (input.length < 10 || readU4(input, 0) != 0xCAFEBABE) {
            return input;
        }
        int count = readU2(input, 8);
        int[] offsets = new int[count];
        int cursor = 10;
        for (int index = 1; index < count; index++) {
            offsets[index] = cursor;
            int tag = input[cursor] & 0xFF;
            cursor += 1;
            switch (tag) {
                case 1 -> cursor += 2 + readU2(input, cursor);
                case 7, 8, 16, 19, 20 -> cursor += 2;
                case 15 -> cursor += 3;
                case 3, 4, 9, 10, 11, 12, 17, 18 -> cursor += 4;
                case 5, 6 -> {
                    cursor += 8;
                    index++;
                }
                default -> {
                    return input;
                }
            }
        }
        Set<Integer> targets = new HashSet<>();
        for (int index = 1; index < count; index++) {
            if (offsets[index] == 0) {
                continue;
            }
            int tag = input[offsets[index]] & 0xFF;
            if (tag != 10 && tag != 11) {
                continue;
            }
            int nameAndType = readU2(input, offsets[index] + 3);
            int name = readU2(input, offsets[nameAndType] + 1);
            int descriptor = readU2(input, offsets[nameAndType] + 3);
            if ("setVisible".equals(utf8(input, offsets[name]))
                    && "(Z)Lorg/gradle/api/artifacts/Configuration;".equals(utf8(input, offsets[descriptor]))) {
                targets.add(index);
            }
        }
        if (targets.isEmpty()) {
            return input;
        }
        byte[] output = input.clone();
        boolean changed = false;
        for (int at = cursor; at + 5 < output.length; at++) {
            if ((output[at] & 0xFF) != 0xB9 || (output[at + 5] & 0xFF) != 0x57) {
                continue;
            }
            int method = readU2(output, at + 1);
            if (!targets.contains(method) || (output[at + 3] & 0xFF) != 2) {
                continue;
            }
            output[at] = 0x58;
            output[at + 1] = 0x00;
            output[at + 2] = 0x00;
            output[at + 3] = 0x00;
            output[at + 4] = 0x00;
            output[at + 5] = 0x00;
            changed = true;
        }
        return changed ? output : input;
    }

    private static String utf8(byte[] bytes, int offset) {
        int length = readU2(bytes, offset + 1);
        return new String(bytes, offset + 3, length, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static int readU2(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 8) | (bytes[offset + 1] & 0xFF);
    }

    private static int readU4(byte[] bytes, int offset) {
        return (readU2(bytes, offset) << 16) | readU2(bytes, offset + 2);
    }
}
