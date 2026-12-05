package com.codecollab.execution;

import com.codecollab.dto.request.ExecutionRequest;
import com.codecollab.dto.response.ExecutionResponse;
import com.codecollab.exception.BadRequestException;
import com.codecollab.security.CorrelationIdFilter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

@Service
@Slf4j
public class DockerExecutionServiceImpl implements ExecutionService {

    static final int MAX_SOURCE_CODE_LENGTH = 65_536;
    static final int MAX_STDIN_LENGTH = 16_384;
    static final int MAX_OUTPUT_CHARS = 65_536;
    static final String OUTPUT_TRUNCATED_SUFFIX = "\n... [Output truncated at 65536 characters]";

    private static final String DOCKER_PIDS_LIMIT = "64";
    private static final String DOCKER_TMPFS_SPEC = "/tmp:rw,noexec,nosuid,size=64m";
    private static final Pattern SAFE_FILE_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9_][A-Za-z0-9._-]{0,63}$");
    private static final Pattern SAFE_JAVA_CLASS_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,58}$");
    private static final Set<String> RESERVED_FILE_NAMES = Set.of("input.txt", "solution");

    @Value("${codecollab.execution.docker-enabled:false}")
    private boolean dockerEnabled;

    @Value("${codecollab.execution.timeout-seconds:10}")
    private int timeoutSeconds;

    @Value("${codecollab.execution.memory-limit:256m}")
    private String memoryLimit;

    @Value("${codecollab.execution.cpu-limit:0.5}")
    private String cpuLimit;

    private static final Set<String> ALLOWED_LANGUAGES = Set.of("java", "python", "cpp");

    @Override
    public ExecutionResponse executeCode(ExecutionRequest request) {
        if (request == null || request.getLanguage() == null) {
            throw new BadRequestException("Language is required");
        }
        String language = request.getLanguage().toLowerCase(Locale.ROOT).trim();
        if (!ALLOWED_LANGUAGES.contains(language)) {
            throw new BadRequestException("Unsupported execution language: " + language +
                    ". Allowed languages are: " + String.join(", ", ALLOWED_LANGUAGES));
        }

        if (request.getSourceCode() == null || request.getSourceCode().isBlank()) {
            throw new BadRequestException("Source code cannot be empty");
        }
        if (request.getSourceCode().length() > MAX_SOURCE_CODE_LENGTH) {
            throw new BadRequestException("Source code cannot exceed " + MAX_SOURCE_CODE_LENGTH + " characters");
        }
        if (request.getStdin() != null && request.getStdin().length() > MAX_STDIN_LENGTH) {
            throw new BadRequestException("Standard input cannot exceed " + MAX_STDIN_LENGTH + " characters");
        }

        String executionFileName = resolveExecutionFileName(language, request.getFileName());

        // Check if Docker is available
        if (!isDockerAvailable()) {
            return ExecutionResponse.builder()
                    .stdout("")
                    .stderr("Docker engine is not active on this environment.\n" +
                            "For security, code execution is restricted to isolated non-root containers.\n" +
                            "Please ensure Docker Desktop is running or deploy using docker-compose up.\n" +
                            "Supported sandbox runtimes: Java 21, Python 3, C++.")
                    .exitCode(1)
                    .status("DOCKER_UNAVAILABLE")
                    .executionTimeMs(0)
                    .build();
        }

        Path tempDir = null;
        long startTime = System.currentTimeMillis();

        try {
            tempDir = Files.createTempDirectory("codecollab_exec_");
            Path inputFile = tempDir.resolve("input.txt").normalize();
            Path codeFile = tempDir.resolve(executionFileName).normalize();
            if (!codeFile.getParent().equals(tempDir.normalize()) || codeFile.equals(inputFile)) {
                throw new BadRequestException("Invalid execution target filename");
            }

            Files.writeString(codeFile, request.getSourceCode(), StandardCharsets.UTF_8);
            Files.writeString(inputFile, request.getStdin() != null ? request.getStdin() : "", StandardCharsets.UTF_8);

            return runInContainer(language, executionFileName, tempDir, startTime);

        } catch (BadRequestException ex) {
            throw ex;
        } catch (Exception ex) {
            long executionTime = System.currentTimeMillis() - startTime;
            String referenceId = CorrelationIdFilter.currentOrGenerateCorrelationId();
            log.error("Execution error [referenceId={}]: ", referenceId, ex);
            return ExecutionResponse.builder()
                    .stdout("")
                    .stderr("Execution engine failure (reference: " + referenceId + ")")
                    .exitCode(1)
                    .status("ERROR")
                    .executionTimeMs(executionTime)
                    .build();
        } finally {
            if (tempDir != null) {
                deleteDirectoryRecursively(tempDir);
            }
        }
    }

    private ExecutionResponse runInContainer(String language, String executionFileName, Path tempDir, long startTime) {
        String containerName = "codecollab-exec-" + UUID.randomUUID();
        ProcessBuilder pb = buildContainerProcessBuilder(language, executionFileName, tempDir, containerName);
        return executeContainerProcess(pb, language, startTime, containerName);
    }

    ProcessBuilder buildContainerProcessBuilder(String language, String safeFileName, Path tempDir, String containerName) {
        String imageName;
        List<String> command;

        switch (language) {
            case "java" -> {
                imageName = "codecollab-java:latest";
                String baseName = safeFileName.endsWith(".java")
                        ? safeFileName.substring(0, safeFileName.length() - 5)
                        : safeFileName;
                // Pass filenames as positional parameters ($1, $2), never interpolated into sh -c text
                command = List.of(
                        "sh", "-c",
                        "javac \"$1\" && exec java \"$2\" < input.txt",
                        "sh", safeFileName, baseName
                );
            }
            case "python" -> {
                imageName = "codecollab-python:latest";
                command = List.of("sh", "-c", "exec python3 script.py < input.txt");
            }
            case "cpp" -> {
                imageName = "codecollab-cpp:latest";
                command = List.of("sh", "-c", "g++ -O2 solution.cpp -o solution && exec ./solution < input.txt");
            }
            default -> throw new BadRequestException("Unsupported language: " + language);
        }

        String memLimit = StringUtils.hasText(memoryLimit) ? memoryLimit : "256m";
        String cpus = StringUtils.hasText(cpuLimit) ? cpuLimit : "0.5";

        List<String> dockerArgs = new ArrayList<>();
        dockerArgs.add("docker");
        dockerArgs.add("run");
        dockerArgs.add("--rm");
        dockerArgs.add("--name");
        dockerArgs.add(containerName);
        dockerArgs.add("--network");
        dockerArgs.add("none");
        dockerArgs.add("--memory");
        dockerArgs.add(memLimit);
        dockerArgs.add("--memory-swap");
        dockerArgs.add(memLimit);
        dockerArgs.add("--cpus");
        dockerArgs.add(cpus);
        dockerArgs.add("--pids-limit");
        dockerArgs.add(DOCKER_PIDS_LIMIT);
        dockerArgs.add("--cap-drop=ALL");
        dockerArgs.add("--security-opt=no-new-privileges:true");
        dockerArgs.add("--read-only");
        dockerArgs.add("--tmpfs");
        dockerArgs.add(DOCKER_TMPFS_SPEC);
        dockerArgs.add("--user");
        dockerArgs.add("1000:1000");
        dockerArgs.add("-v");
        dockerArgs.add(tempDir.toAbsolutePath().toString().replace("\\", "/") + ":/workspace");
        dockerArgs.add("-w");
        dockerArgs.add("/workspace");
        dockerArgs.add(imageName);
        dockerArgs.addAll(command);

        ProcessBuilder pb = new ProcessBuilder(dockerArgs);
        pb.redirectErrorStream(false);
        return pb;
    }

    ExecutionResponse executeContainerProcess(ProcessBuilder pb, String language, long startTime) {
        return executeContainerProcess(pb, language, startTime, null);
    }

    ExecutionResponse executeContainerProcess(ProcessBuilder pb, String language, long startTime, String containerName) {
        try {
            return executeStartedProcess(pb.start(), language, startTime, containerName);
        } catch (Exception ex) {
            if (containerName != null) {
                forceRemoveContainer(containerName);
            }
            String referenceId = CorrelationIdFilter.currentOrGenerateCorrelationId();
            log.error("Container execution exception [referenceId={}]", referenceId, ex);
            return ExecutionResponse.builder()
                    .stdout("")
                    .stderr("Execution failed (reference: " + referenceId + ")")
                    .exitCode(1)
                    .status("ERROR")
                    .executionTimeMs(System.currentTimeMillis() - startTime)
                    .build();
        }
    }

    ExecutionResponse executeStartedProcess(Process process, String language, long startTime) {
        return executeStartedProcess(process, language, startTime, null);
    }

    ExecutionResponse executeStartedProcess(Process process, String language, long startTime, String containerName) {
        ExecutorService streamExecutor = Executors.newFixedThreadPool(2);
        Future<String> stdoutFuture = null;
        Future<String> stderrFuture = null;
        try {
            final Process startedProcess = process;

            stdoutFuture = streamExecutor.submit(() -> readStream(startedProcess.getInputStream()));
            stderrFuture = streamExecutor.submit(() -> readStream(startedProcess.getErrorStream()));

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            long executionTime = System.currentTimeMillis() - startTime;

            if (!finished) {
                process.destroyForcibly();
                if (containerName != null) {
                    forceRemoveContainer(containerName);
                }
                return ExecutionResponse.builder()
                        .stdout("")
                        .stderr("Execution timed out after " + timeoutSeconds + " seconds")
                        .exitCode(124)
                        .status("TIMEOUT")
                        .executionTimeMs(executionTime)
                        .build();
            }

            int exitCode = process.exitValue();
            String stdout = stdoutFuture.get(1, TimeUnit.SECONDS);
            String stderr = stderrFuture.get(1, TimeUnit.SECONDS);

            String status = determineStatus(exitCode, stdout, stderr, language);

            return ExecutionResponse.builder()
                    .stdout(stdout)
                    .stderr(stderr)
                    .exitCode(exitCode)
                    .status(status)
                    .executionTimeMs(executionTime)
                    .build();

        } catch (TimeoutException ex) {
            process.destroyForcibly();
            if (containerName != null) {
                forceRemoveContainer(containerName);
            }
            return ExecutionResponse.builder()
                    .stdout("")
                    .stderr("Execution stream read timed out")
                    .exitCode(124)
                    .status("TIMEOUT")
                    .executionTimeMs(System.currentTimeMillis() - startTime)
                    .build();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            if (containerName != null) {
                forceRemoveContainer(containerName);
            }
            return ExecutionResponse.builder()
                    .stdout("")
                    .stderr("Execution was interrupted")
                    .exitCode(1)
                    .status("ERROR")
                    .executionTimeMs(System.currentTimeMillis() - startTime)
                    .build();
        } catch (Exception ex) {
            process.destroyForcibly();
            if (containerName != null) {
                forceRemoveContainer(containerName);
            }
            String referenceId = CorrelationIdFilter.currentOrGenerateCorrelationId();
            log.error("Container execution exception [referenceId={}]", referenceId, ex);
            return ExecutionResponse.builder()
                    .stdout("")
                    .stderr("Execution failed (reference: " + referenceId + ")")
                    .exitCode(1)
                    .status("ERROR")
                    .executionTimeMs(System.currentTimeMillis() - startTime)
                    .build();
        } finally {
            if (stdoutFuture != null) stdoutFuture.cancel(true);
            if (stderrFuture != null) stderrFuture.cancel(true);
            if (process != null) {
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
                closeQuietly(process.getOutputStream());
            }
            streamExecutor.shutdownNow();
        }
    }

    void forceRemoveContainer(String containerName) {
        if (!StringUtils.hasText(containerName)) {
            return;
        }
        boolean wasInterrupted = Thread.interrupted();
        Process rmProcess = null;
        try {
            rmProcess = new ProcessBuilder("docker", "rm", "-f", containerName)
                    .redirectErrorStream(true)
                    .start();
            boolean completed = rmProcess.waitFor(5, TimeUnit.SECONDS);
            if (!completed) {
                rmProcess.destroyForcibly();
            }
        } catch (InterruptedException ex) {
            wasInterrupted = true;
            if (rmProcess != null) {
                rmProcess.destroyForcibly();
            }
        } catch (Exception ex) {
            log.warn("Failed to remove timed-out container {}: {}", containerName, ex.getMessage());
        } finally {
            if (rmProcess != null) {
                closeQuietly(rmProcess.getInputStream());
                closeQuietly(rmProcess.getErrorStream());
                closeQuietly(rmProcess.getOutputStream());
            }
            if (wasInterrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    String determineStatus(int exitCode, String stdout, String stderr, String language) {
        if (exitCode == 0) {
            return "SUCCESS";
        }
        String safeStderr = stderr != null ? stderr : "";
        String lang = language != null ? language.toLowerCase(Locale.ROOT) : "";
        if ("java".equals(lang) && (safeStderr.contains("error:") || safeStderr.contains("javac"))) {
            return "COMPILATION_ERROR";
        }
        if ("cpp".equals(lang) && (safeStderr.contains("error:") || safeStderr.contains("g++"))) {
            return "COMPILATION_ERROR";
        }
        return "RUNTIME_ERROR";
    }

    String readStream(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            char[] buffer = new char[4096];
            int totalRead = 0;
            boolean truncated = false;
            int readCount;
            while ((readCount = reader.read(buffer)) != -1) {
                int remaining = MAX_OUTPUT_CHARS - totalRead;
                if (remaining <= 0) {
                    truncated = true;
                    break;
                }
                if (readCount > remaining) {
                    sb.append(buffer, 0, remaining);
                    truncated = true;
                    break;
                }
                sb.append(buffer, 0, readCount);
                totalRead += readCount;
            }
            if (truncated) {
                sb.append(OUTPUT_TRUNCATED_SUFFIX);
            }
            return sb.toString();
        }
    }

    private void closeQuietly(Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
            // Ignore close failure on process cleanup
        }
    }

    String resolveExecutionFileName(String language, String rawFileName) {
        if (rawFileName != null && !rawFileName.isEmpty()) {
            if (rawFileName.chars().anyMatch(Character::isWhitespace)) {
                throw new BadRequestException("Invalid file name: whitespace is not permitted");
            }
            if (rawFileName.contains("..") || rawFileName.contains("/") || rawFileName.contains("\\")) {
                throw new BadRequestException("Invalid file name: path traversal or directory separators are not permitted");
            }
            if (rawFileName.startsWith("-")) {
                throw new BadRequestException("Invalid file name: leading hyphens are not permitted");
            }
            if (!SAFE_FILE_NAME_PATTERN.matcher(rawFileName).matches()) {
                throw new BadRequestException("Invalid file name: contains unsupported characters");
            }
            if (RESERVED_FILE_NAMES.contains(rawFileName.toLowerCase(Locale.ROOT))) {
                throw new BadRequestException("Invalid file name: '" + rawFileName + "' is a reserved execution filename");
            }
            if ("java".equals(language) && rawFileName.endsWith(".java")) {
                String baseName = rawFileName.substring(0, rawFileName.length() - 5);
                if (!SAFE_JAVA_CLASS_PATTERN.matcher(baseName).matches()) {
                    throw new BadRequestException("Invalid Java file name: class name must be a valid Java identifier");
                }
                return rawFileName;
            }
        }

        return switch (language) {
            case "java" -> "Main.java";
            case "python" -> "script.py";
            case "cpp" -> "solution.cpp";
            default -> throw new BadRequestException("Unsupported language: " + language);
        };
    }

    boolean isDockerAvailable() {
        if (!dockerEnabled) {
            return false;
        }
        Process process = null;
        try {
            process = new ProcessBuilder("docker", "--version")
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(2, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return false;
        } catch (Exception e) {
            if (process != null) {
                process.destroyForcibly();
            }
            return false;
        } finally {
            if (process != null) {
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
                closeQuietly(process.getOutputStream());
            }
        }
    }

    private void deleteDirectoryRecursively(Path path) {
        try {
            if (Files.exists(path)) {
                try (var stream = Files.walk(path)) {
                    stream.sorted(Comparator.reverseOrder())
                            .map(Path::toFile)
                            .forEach(File::delete);
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to delete temp dir: {}", path, ex);
        }
    }
}
