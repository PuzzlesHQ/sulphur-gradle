import dev.puzzleshq.sulphur.util.PEUtil;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Locale;

public class PEUtilTest {

    private static final int I386 = 0x014C;
    private static final int AMD64 = 0x8664;
    private static final int ARM = 0x01C0;
    private static final int ARM64 = 0xAA64;

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        System.out.println("====================================");
        System.out.println("       PEUtil TEST SUITE");
        System.out.println("====================================\n");

        run("Identifies x86 PE", PEUtilTest::identifiesX86Pe);
        run("Identifies x64 PE", PEUtilTest::identifiesX64Pe);
        run("Handles PE header beyond 4096 bytes", PEUtilTest::readsPeHeaderBeyond4096Bytes);
        run("Rejects invalid DOS signature", PEUtilTest::rejectsInvalidDosSignature);
        run("Rejects invalid PE signature", PEUtilTest::rejectsInvalidPeSignature);
        run("Rejects unsupported machine type", PEUtilTest::rejectsUnsupportedMachineType);
        run("Rejects PE offset outside file", PEUtilTest::rejectsPeOffsetOutsideFile);
        run("Restores original file pointer", PEUtilTest::restoresOriginalFilePointer);
        run("Checks compatibility with JVM architecture", PEUtilTest::compatibilityCheckMatchesJvmArchitecture);

        System.out.println("\n====================================");
        System.out.println("             RESULTS");
        System.out.println("====================================");
        System.out.println("Passed: " + passed);
        System.out.println("Failed: " + failed);
        System.out.println("Total:  " + (passed + failed));
        System.out.println("====================================");

        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void run(String name, TestCase test) {
        try {
            test.execute();
            passed++;
            System.out.println("[PASS] " + name);
        } catch (Throwable e) {
            failed++;
            System.out.println("[FAIL] " + name);
            System.out.println("       " + e.getMessage());
        }
    }

    private interface TestCase {
        void execute() throws Exception;
    }

    private static void identifiesX86Pe() throws IOException {
        assertArchitecture(0x80, I386, PEUtil.Architecture.X86);
    }

    private static void identifiesX64Pe() throws IOException {
        assertArchitecture(0x80, AMD64, PEUtil.Architecture.X86_64);
    }

    private static void readsPeHeaderBeyond4096Bytes() throws IOException {
        File file = createPeFile(8192, AMD64);

        try {
            byte[] bytes = Files.readAllBytes(file.toPath());

            // A 4096-byte header buffer cannot contain this PE header.
            check(
                    PEUtil.getArchitecture(bytes, 4096) == null,
                    "Byte-array parser unexpectedly found PE header."
            );

            // The file-based parser should find it regardless of offset.
            try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
                check(
                        PEUtil.getArchitecture(input) == PEUtil.Architecture.X86_64,
                        "File parser failed to identify x64 PE."
                );
            }
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void rejectsInvalidDosSignature() throws IOException {
        File file = createPeFile(0x80, AMD64);

        try {
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.seek(0);
                output.writeByte('N');
            }

            check(
                    readArchitecture(file) == null,
                    "Invalid DOS signature was accepted."
            );
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void rejectsInvalidPeSignature() throws IOException {
        File file = createPeFile(0x80, AMD64);

        try {
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.seek(0x80);
                output.writeByte('X');
            }

            check(
                    readArchitecture(file) == null,
                    "Invalid PE signature was accepted."
            );
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void rejectsUnsupportedMachineType() throws IOException {
        File file = createPeFile(0x80, 0xFFFF);

        try {
            check(
                    readArchitecture(file) == null,
                    "Unsupported machine type was accepted."
            );
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void rejectsPeOffsetOutsideFile() throws IOException {
        File file = createPeFile(0x80, AMD64);

        try {
            try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
                output.seek(0x3C);
                writeIntLE(output, 0x7FFFFFFF);
            }

            check(
                    readArchitecture(file) == null,
                    "Invalid PE offset was accepted."
            );
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void restoresOriginalFilePointer() throws IOException {
        File file = createPeFile(0x80, AMD64);

        try {
            try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
                input.seek(7);

                PEUtil.getArchitecture(input);

                check(
                        input.getFilePointer() == 7L,
                        "File pointer was not restored."
                );
            }
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void compatibilityCheckMatchesJvmArchitecture()
            throws IOException {

        String arch = System.getProperty("os.arch")
                .toLowerCase(Locale.ROOT);

        int machine = machineForArchitecture(arch);

        if (machine == -1) {
            throw new IllegalStateException(
                    "Unsupported JVM architecture: " + arch
            );
        }

        File file = createPeFile(0x80, machine);

        try {
            try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
                check(
                        PEUtil.isCompatiblePE(input),
                        "Matching PE architecture was reported incompatible."
                );
            }
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static void assertArchitecture(
            int offset,
            int machine,
            PEUtil.Architecture expected
    ) throws IOException {

        File file = createPeFile(offset, machine);

        try {
            PEUtil.Architecture actual = readArchitecture(file);

            check(
                    actual == expected,
                    "Expected " + expected + " but got " + actual
            );
        } finally {
            Files.deleteIfExists(file.toPath());
        }
    }

    private static PEUtil.Architecture readArchitecture(File file)
            throws IOException {

        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            return PEUtil.getArchitecture(input);
        }
    }

    private static int machineForArchitecture(String arch) {
        if ("x86".equals(arch)
                || "i386".equals(arch)
                || "i486".equals(arch)
                || "i586".equals(arch)
                || "i686".equals(arch)) {
            return I386;
        }

        if ("amd64".equals(arch) || "x86_64".equals(arch)) {
            return AMD64;
        }

        if ("arm".equals(arch) || "arm32".equals(arch)) {
            return ARM;
        }

        if ("aarch64".equals(arch) || "arm64".equals(arch)) {
            return ARM64;
        }

        return -1;
    }

    private static File createPeFile(int peOffset, int machine)
            throws IOException {

        File file = File.createTempFile("peutil-test-", ".bin");

        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            output.setLength(peOffset + 6L);

            // DOS signature.
            output.seek(0);
            output.writeByte('M');
            output.writeByte('Z');

            // e_lfanew.
            output.seek(0x3C);
            writeIntLE(output, peOffset);

            // PE signature.
            output.seek(peOffset);
            output.writeByte('P');
            output.writeByte('E');
            output.writeByte(0);
            output.writeByte(0);

            // COFF machine identifier.
            writeShortLE(output, machine);
        }

        return file;
    }

    private static void writeIntLE(RandomAccessFile output, int value)
            throws IOException {

        output.writeByte(value & 0xFF);
        output.writeByte((value >>> 8) & 0xFF);
        output.writeByte((value >>> 16) & 0xFF);
        output.writeByte((value >>> 24) & 0xFF);
    }

    private static void writeShortLE(RandomAccessFile output, int value)
            throws IOException {

        output.writeByte(value & 0xFF);
        output.writeByte((value >>> 8) & 0xFF);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}