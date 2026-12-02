package iuh.fit.backend.config;

import com.google.genai.Client;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.io.File;

@Slf4j
@Configuration(proxyBeanMethods = false)
public class SpringAiConfig {

    private static final String DEFAULT_VECTOR_STORE_PATH = "src/main/resources/ai/document/vectorstore.json";

    /**
     * Tự động khởi tạo Google GenAI Client tương thích cả hai loại API Key:
     * <ul>
     *   <li>API Key dạng {@code AQ.*} (Vertex AI Express Mode): bật {@code vertexAI(true)} + {@code apiKey(...)}
     *       để gọi endpoint {@code aiplatform.googleapis.com}.</li>
     *   <li>API Key dạng {@code AIza*} (Google AI Studio / Gemini Developer API): gọi endpoint {@code generativelanguage.googleapis.com}.</li>
     * </ul>
     * Đọc trực tiếp từ Spring {@link Environment} để luôn có đủ giá trị từ {@code application.properties} và {@code .env}
     * ngay cả khi bean được khởi tạo sớm.
     */
    @Bean
    public Client googleGenAiClient(Environment env) {
        String rawKey = env.getProperty("spring.ai.google.genai.api-key", "");
        if (rawKey.isBlank()) {
            rawKey = env.getProperty("AI_API_KEY", "");
        }
        String key = rawKey.trim();
        boolean forceVertexAi = Boolean.parseBoolean(env.getProperty("spring.ai.google.genai.vertex-ai", "false"));
        boolean isVertexExpressKey = forceVertexAi || key.startsWith("AQ.");
        if (isVertexExpressKey) {
            log.info("Khởi tạo Google GenAI Client ở chế độ Vertex AI Express Mode (key prefix: {})",
                    key.length() >= 6 ? key.substring(0, 6) + "..." : "(empty)");
            return Client.builder()
                    .vertexAI(true)
                    .apiKey(key)
                    .build();
        }
        log.info("Khởi tạo Google GenAI Client ở chế độ Gemini Developer API (AI Studio)");
        return Client.builder()
                .apiKey(key)
                .build();
    }

    // 1. Bộ nhớ lịch sử chat theo sessionId
    @Bean
    public ChatMemory chatMemory() {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(20)
                .build();
    }

    // 2. Kho lưu trữ Vector Embeddings (lưu cache ra file JSON trong thư mục ai/document)
    @Bean
    public VectorStore vectorStore(EmbeddingModel embeddingModel, Environment env) {
        String path = env.getProperty("app.ai.vector-store-path", DEFAULT_VECTOR_STORE_PATH);
        if (path == null || path.isBlank()) {
            path = DEFAULT_VECTOR_STORE_PATH;
        }
        File vectorFile = new File(path);
        SimpleVectorStore simpleVectorStore = SimpleVectorStore.builder(embeddingModel).build();
        if (vectorFile.exists() && vectorFile.length() > 0) {
            simpleVectorStore.load(vectorFile);
        }
        return simpleVectorStore;
    }
}
