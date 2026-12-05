package com.codecollab.execution;

import com.codecollab.dto.request.ExecutionRequest;
import com.codecollab.dto.response.ExecutionResponse;
import com.codecollab.exception.BadRequestException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class DockerExecutionServiceImplTest {

    @InjectMocks
    private DockerExecutionServiceImpl executionService;

    @Test
    @DisplayName("determineStatus only treats javac errors as COMPILATION_ERROR for Java")
    void testDetermineStatusPrecedenceAcrossLanguages() {
        assertEquals(
                "RUNTIME_ERROR",
                executionService.determineStatus(1, "", "sh: javac: command not found", "python")
        );
        assertEquals(
                "RUNTIME_ERROR",
                executionService.determineStatus(1, "", "javac: command not found", "cpp")
        );
        assertEquals(
                "RUNTIME_ERROR",
                executionService.determineStatus(1, "", "error: invalid syntax in script", "python")
        );
        assertEquals(
                "COMPILATION_ERROR",
                executionService.determineStatus(1, "", "Main.java:2: error: ';' expected", "java")
        );
        assertEquals(
                "COMPILATION_ERROR",
                executionService.determineStatus(1, "", "javac: file not found", "java")
        );
        assertEquals(
                "COMPILATION_ERROR",
                executionService.determineStatus(1, "", "main.cpp:2: error: expected ';'", "cpp")
        );
        assertEquals(
                "SUCCESS",
                executionService.determineStatus(0, "Hello", "", "java")
        );
    }

    @Test
    @DisplayName("executeStartedProcess closes streams and captures output on success")
    void testExecuteStartedProcessSuccessClosesStreams() {
        AtomicBoolean stdoutClosed = new AtomicBoolean(false);
        AtomicBoolean stderrClosed = new AtomicBoolean(false);
        AtomicBoolean stdinClosed = new AtomicBoolean(false);

        InputStream stdout = trackingInputStream("hello world\n", stdoutClosed);
        InputStream stderr = trackingInputStream("", stderrClosed);
        OutputStream stdin = trackingOutputStream(stdinClosed);

        FakeProcess process = new FakeProcess(stdout, stderr, stdin, true, 0, false);

        ExecutionResponse response = executionService.executeStartedProcess(
                process,
                "python",
                System.currentTimeMillis()
        );

        assertEquals("SUCCESS", response.getStatus());
        assertEquals("hello world\n", response.getStdout());
        assertEquals("", response.getStderr());
        assertFalse(process.destroyedForcibly.get());
        assertTrue(stdoutClosed.get(), "stdout should be closed");
        assertTrue(stderrClosed.get(), "stderr should be closed");
        assertTrue(stdinClosed.get(), "stdin should be closed");
    }

    @Test
    @DisplayName("executeStartedProcess destroys process, removes container, and closes streams on timeout")
    void testExecuteStartedProcessTimeoutCleansResources() {
        AtomicBoolean stdoutClosed = new AtomicBoolean(false);
        AtomicBoolean stderrClosed = new AtomicBoolean(false);
        AtomicBoolean stdinClosed = new AtomicBoolean(false);

        InputStream stdout = trackingInputStream("partial\n", stdoutClosed);
        InputStream stderr = trackingInputStream("", stderrClosed);
        OutputStream stdin = trackingOutputStream(stdinClosed);

        FakeProcess process = new FakeProcess(stdout, stderr, stdin, false, 0, false);
        RecordingExecutionService recorder = new RecordingExecutionService();

        ExecutionResponse response = recorder.executeStartedProcess(
                process,
                "python",
                System.currentTimeMillis(),
                "codecollab-exec-timeout-1"
        );

        assertEquals("TIMEOUT", response.getStatus());
        assertTrue(process.destroyedForcibly.get(), "process should be forcibly destroyed on timeout");
        assertEquals(List.of("codecollab-exec-timeout-1"), recorder.removedContainers);
        assertTrue(stdoutClosed.get(), "stdout should be closed on timeout");
        assertTrue(stderrClosed.get(), "stderr should be closed on timeout");
        assertTrue(stdinClosed.get(), "stdin should be closed on timeout");
    }

    @Test
    @DisplayName("executeStartedProcess restores interrupt, removes container, and closes streams when interrupted")
    void testExecuteStartedProcessInterruptionCleansResources() {
        AtomicBoolean stdoutClosed = new AtomicBoolean(false);
        AtomicBoolean stderrClosed = new AtomicBoolean(false);
        AtomicBoolean stdinClosed = new AtomicBoolean(false);

        InputStream stdout = trackingInputStream("", stdoutClosed);
        InputStream stderr = trackingInputStream("", stderrClosed);
        OutputStream stdin = trackingOutputStream(stdinClosed);

        FakeProcess process = new FakeProcess(stdout, stderr, stdin, true, 0, true);
        RecordingExecutionService recorder = new RecordingExecutionService();

        try {
            ExecutionResponse response = recorder.executeStartedProcess(
                    process,
                    "python",
                    System.currentTimeMillis(),
                    "codecollab-exec-interrupt-1"
            );

            assertNotNull(response);
            assertEquals("ERROR", response.getStatus());
            assertTrue(Thread.currentThread().isInterrupted(), "interrupt status should be preserved");
            assertTrue(process.destroyedForcibly.get(), "process should be forcibly destroyed on interrupt");
            assertEquals(List.of("codecollab-exec-interrupt-1"), recorder.removedContainers);
            assertTrue(stdoutClosed.get(), "stdout should be closed on interrupt");
            assertTrue(stderrClosed.get(), "stderr should be closed on interrupt");
            assertTrue(stdinClosed.get(), "stdin should be closed on interrupt");
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    @DisplayName("Rejects shell injection payloads, flags, traversal, and reserved filenames in executeCode")
    void testRejectsMaliciousExecutionFileNames() {
        List<String> maliciousNames = List.of(
                "my file.py",
                "Main.java;rm -rf /",
                "Main.java;id",
                "run&&whoami.py",
                "run|cat.cpp",
                "`id`.py",
                "$(id).java",
                "-J-Xmx1g",
                "-O2.cpp",
                "../Main.java",
                "dir/Main.java",
                "dir\\Main.java",
                "..",
                "input.txt",
                "INPUT.TXT",
                "solution"
        );

        for (String badName : maliciousNames) {
            for (String lang : List.of("java", "python", "cpp")) {
                ExecutionRequest req = ExecutionRequest.builder()
                        .language(lang)
                        .sourceCode("print(1)")
                        .fileName(badName)
                        .build();
                assertThrows(
                        BadRequestException.class,
                        () -> executionService.executeCode(req),
                        "Expected BadRequestException for lang=" + lang + " fileName=" + badName
                );
            }
        }
    }

    @Test
    @DisplayName("Validates and resolves safe internal filenames across Java, Python, and C++")
    void testValidFileNameResolutionAndReservedProtection() {
        assertEquals("Main.java", executionService.resolveExecutionFileName("java", null));
        assertEquals("Main.java", executionService.resolveExecutionFileName("java", ""));
        assertEquals("HelloWorld.java", executionService.resolveExecutionFileName("java", "HelloWorld.java"));

        assertEquals("script.py", executionService.resolveExecutionFileName("python", null));
        assertEquals("script.py", executionService.resolveExecutionFileName("python", "custom_script.py"));

        assertEquals("solution.cpp", executionService.resolveExecutionFileName("cpp", null));
        assertEquals("solution.cpp", executionService.resolveExecutionFileName("cpp", "algo.cpp"));

        assertThrows(BadRequestException.class,
                () -> executionService.resolveExecutionFileName("java", "Bad-Class.java"));
        assertThrows(BadRequestException.class,
                () -> executionService.resolveExecutionFileName("java", "input.txt"));
    }

    @Test
    @DisplayName("Enforces request size limits for source code and stdin")
    void testRequestSizeLimitsEnforced() {
        String oversizedCode = "a".repeat(DockerExecutionServiceImpl.MAX_SOURCE_CODE_LENGTH + 1);
        ExecutionRequest hugeCodeReq = ExecutionRequest.builder()
                .language("python")
                .sourceCode(oversizedCode)
                .build();
        assertThrows(BadRequestException.class, () -> executionService.executeCode(hugeCodeReq));

        String oversizedStdin = "b".repeat(DockerExecutionServiceImpl.MAX_STDIN_LENGTH + 1);
        ExecutionRequest hugeStdinReq = ExecutionRequest.builder()
                .language("python")
                .sourceCode("print(input())")
                .stdin(oversizedStdin)
                .build();
        assertThrows(BadRequestException.class, () -> executionService.executeCode(hugeStdinReq));
    }

    @Test
    @DisplayName("Container command enforces Docker hardening flags and never interpolates filenames into shell strings")
    void testDockerHardeningFlagsAndNoCommandInterpolation() {
        Path workspace = Path.of("tmp-workspace");

        ProcessBuilder javaPb = executionService.buildContainerProcessBuilder(
                "java", "HelloWorld.java", workspace, "codecollab-exec-abc");
        List<String> javaCmd = javaPb.command();
        assertTrue(javaCmd.containsAll(List.of(
                "docker", "run", "--rm",
                "--name", "codecollab-exec-abc",
                "--network", "none",
                "--pids-limit", "64",
                "--cap-drop=ALL",
                "--security-opt=no-new-privileges:true",
                "--read-only",
                "--tmpfs", "/tmp:rw,noexec,nosuid,size=64m",
                "--user", "1000:1000"
        )));
        int shCIndex = javaCmd.indexOf("-c");
        assertTrue(shCIndex > 0);
        String javaScript = javaCmd.get(shCIndex + 1);
        assertFalse(javaScript.contains("HelloWorld"), "Java filename must not be interpolated into sh -c script");
        assertEquals("HelloWorld.java", javaCmd.get(shCIndex + 3));
        assertEquals("HelloWorld", javaCmd.get(shCIndex + 4));

        ProcessBuilder pythonPb = executionService.buildContainerProcessBuilder(
                "python", "script.py", workspace, "codecollab-exec-py");
        assertTrue(pythonPb.command().contains("exec python3 script.py < input.txt"));

        ProcessBuilder cppPb = executionService.buildContainerProcessBuilder(
                "cpp", "solution.cpp", workspace, "codecollab-exec-cpp");
        assertTrue(cppPb.command().contains("g++ -O2 solution.cpp -o solution && exec ./solution < input.txt"));
    }

    @Test
    @DisplayName("readStream bounds stdout/stderr size and appends truncation marker")
    void testReadStreamBoundsLargeOutput() throws IOException {
        String huge = "X".repeat(DockerExecutionServiceImpl.MAX_OUTPUT_CHARS + 5000);
        ByteArrayInputStream input = new ByteArrayInputStream(huge.getBytes(StandardCharsets.UTF_8));

        String result = executionService.readStream(input);

        assertTrue(result.endsWith(DockerExecutionServiceImpl.OUTPUT_TRUNCATED_SUFFIX));
        assertEquals(
                DockerExecutionServiceImpl.MAX_OUTPUT_CHARS + DockerExecutionServiceImpl.OUTPUT_TRUNCATED_SUFFIX.length(),
                result.length()
        );
    }

    @Test
    @DisplayName("Docker execution remains disabled by default")
    void testDockerExecutionDisabledByDefault() {
        assertFalse(executionService.isDockerAvailable());
        ExecutionRequest validReq = ExecutionRequest.builder()
                .language("java")
                .sourceCode("public class Main { public static void main(String[] a) {} }")
                .fileName("Main.java")
                .build();
        ExecutionResponse res = executionService.executeCode(validReq);
        assertEquals("DOCKER_UNAVAILABLE", res.getStatus());
    }

    private static final class RecordingExecutionService extends DockerExecutionServiceImpl {
        final List<String> removedContainers = new ArrayList<>();

        @Override
        void forceRemoveContainer(String containerName) {
            removedContainers.add(containerName);
        }
    }

    private static final class FakeProcess extends Process {
        private final InputStream stdout;
        private final InputStream stderr;
        private final OutputStream stdin;
        private final boolean finished;
        private final int exitCode;
        private final boolean throwInterrupt;
        final AtomicBoolean destroyedForcibly = new AtomicBoolean(false);

        private FakeProcess(
                InputStream stdout,
                InputStream stderr,
                OutputStream stdin,
                boolean finished,
                int exitCode,
                boolean throwInterrupt
        ) {
            this.stdout = stdout;
            this.stderr = stderr;
            this.stdin = stdin;
            this.finished = finished;
            this.exitCode = exitCode;
            this.throwInterrupt = throwInterrupt;
        }

        @Override
        public OutputStream getOutputStream() {
            return stdin;
        }

        @Override
        public InputStream getInputStream() {
            return stdout;
        }

        @Override
        public InputStream getErrorStream() {
            return stderr;
        }

        @Override
        public int waitFor() throws InterruptedException {
            if (throwInterrupt) {
                throw new InterruptedException("test interrupt");
            }
            return exitCode;
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
            if (throwInterrupt) {
                throw new InterruptedException("test interrupt");
            }
            return finished;
        }

        @Override
        public int exitValue() {
            return exitCode;
        }

        @Override
        public void destroy() {
            destroyedForcibly.set(true);
        }

        @Override
        public Process destroyForcibly() {
            destroyedForcibly.set(true);
            return this;
        }
    }

    private static InputStream trackingInputStream(String content, AtomicBoolean closedFlag) {
        return new FilterInputStream(new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8))) {
            @Override
            public void close() throws IOException {
                closedFlag.set(true);
                super.close();
            }
        };
    }

    private static OutputStream trackingOutputStream(AtomicBoolean closedFlag) {
        return new FilterOutputStream(new ByteArrayOutputStream()) {
            @Override
            public void close() throws IOException {
                closedFlag.set(true);
                super.close();
            }
        };
    }
}
