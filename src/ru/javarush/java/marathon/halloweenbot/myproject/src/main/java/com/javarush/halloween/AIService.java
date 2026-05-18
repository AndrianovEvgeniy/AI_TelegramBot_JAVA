package com.javarush.halloween;

import com.google.common.collect.ImmutableList;
import com.google.genai.Client;
import com.google.genai.types.*;
import io.github.cdimascio.dotenv.Dotenv;
import net.coobird.thumbnailator.Thumbnails;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

public class AIService {
    // Модели — для работы с текстом, картинками и видео
    private static final String TEXT_MODEL = "gemini-2.5-flash";
    private static final String IMAGE_MODEL = "gemini-2.5-flash-image";
    private static final String VIDEO_MODEL = "veo-3.0-fast-generate-001";

    // Настройки безопасности
    private static final SafetySetting[] safetySettings = new SafetySetting[]{
            SafetySetting.builder() // Разрешаем «хоррор» и кровь как художественный/киношный образ
                    .category(HarmCategory.Known.HARM_CATEGORY_DANGEROUS_CONTENT)
                    .threshold(HarmBlockThreshold.Known.BLOCK_NONE)
                    .build(),
            SafetySetting.builder() // Любой сексуальный контент блокируем максимально строго.
                    .category(HarmCategory.Known.HARM_CATEGORY_SEXUALLY_EXPLICIT)
                    .threshold(HarmBlockThreshold.Known.BLOCK_NONE)
                    .build()
    };

    // Внутренние данные
    private final Path root;
    private final Client client;
    private final GenerateContentConfig config;

    public AIService() {
        // Загружаем настройки из файла `.env`
        Dotenv env = Dotenv.configure().ignoreIfMissing().load();

        var options = HttpOptions.builder()
                .baseUrl(env.get("BASE_URL"))
                .apiVersion(env.get("API_VERSION"))
                .build();

        this.client = Client.builder()
                .apiKey(env.get("GOOGLE_API_KEY"))
                .httpOptions(options)
                .build();

        this.config = GenerateContentConfig.builder()
                .safetySettings(safetySettings)
                .build();

        // Формируем абсолютный путь к папке с ресурсами
        this.root = SimpleTelegramBot.getProjectRoot();
    }

    /**
     * Простой текстовый запрос к Google Gemini: текст --> текст
     */
    public String askForAnswer(String text) {
        var response = client.models.generateContent(TEXT_MODEL, text, config);
        return response.text();
    }

    /**
     * Генерация изображения по тексту с помощью Google Gemini 2.5 Flash Image Preview.
     */
    public void createImage(String prompt, Path outputPath) {
        var resp = client.models.generateContent(IMAGE_MODEL, prompt, config);
        writeImageResponse(resp, outputPath);
    }

    /**
     * Редактирование изображения: исходная картинка + текстовая инструкция.
     */
    public void editImage(Path inputPath, String prompt, Path outputPath) {
        Part text = Part.fromText(prompt);
        Part image = partFromLocalFile(inputPath);
        Content content = Content.fromParts(text, image);

        GenerateContentResponse resp = client.models.generateContent(IMAGE_MODEL, content, config);
        writeImageResponse(resp, outputPath);
    }

    /**
     * Объединение нескольких изображений по текстовой инструкции.
     */
    public void mergeImages(List<Path> inputList, String prompt, Path outputPath) {
        // сначала текст-инструкция
        List<Part> parts = new ArrayList<>();
        parts.add(Part.fromText(prompt));

        // затем картинки
        for (Path p : inputList) {
            parts.add(partFromLocalFile(p));
        }
        Content content = Content.fromParts(parts.toArray(Part[]::new));

        GenerateContentResponse resp = client.models.generateContent(IMAGE_MODEL, content, config);
        writeImageResponse(resp, outputPath);
    }

    /**
     * Генерация короткого видео по тексту и стартовому кадру (изображению).
     * Используется модель Google Gemini Flash Veo 3. Всегда 8 секунд.
     */
    public void videoFromTextAndImage(Path inputImage, String prompt, Path outVideo) {
        inputImage = inputImage.isAbsolute() ? inputImage : root.resolve(inputImage);
        Image img = Image.fromFile(inputImage.toString());

        // Базовая конфигурация (подставь нужные параметры — длительность/AR и т.п.)
        GenerateVideosConfig cfg = GenerateVideosConfig.builder()
                .aspectRatio("9:16")
                .numberOfVideos(1)
                .build();

        // Стартуем долгую операцию
        GenerateVideosOperation op = client.models.generateVideos(VIDEO_MODEL, prompt, img, cfg);
        writeVideoResponse(op, outVideo);
    }

    /**
     * Разбор ответа generateContent и сохранение картинки.
     */
    private void writeImageResponse(GenerateContentResponse resp, Path outputPath) {
        final String errorMessage = "ИИ не смог создать картинку. Попробуйте другой промпт.";
        final String noContentMessage = "Ответ от ИИ не содержит изображения. Попробуйте другой промпт.";
        final String imageSafetyMessage = "Запрос отклонён фильтрами безопасности. Попробуйте изменить описание.";

        // Проверка срабатывания фильтров
        FinishReason finishReason = resp.finishReason();
        var finishKey = finishReason.knownEnum();
        if (finishKey == FinishReason.Known.IMAGE_SAFETY)
            throw new RuntimeException(imageSafetyMessage);

        // Пустой ответ
        ImmutableList<Part> parts = resp.parts();
        if (parts == null || parts.isEmpty()) {
            throw new RuntimeException(noContentMessage);
        }

        // Выведем возможные текстовые пояснения
        parts.stream()
                .map(Part::text)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .forEach(System.out::println);

        // Ищем изображение и сохраняем его
        for (Part part : Objects.requireNonNull(resp.parts())) {
            Optional<Blob> optionalBlob = part.inlineData();
            if (optionalBlob.isPresent() && optionalBlob.get().data().isPresent()) {
                Blob blob = optionalBlob.get();
                String mime = blob.mimeType().orElse("image/png");
                saveImageAsJpeg(outputPath, blob.data().get(), mime);
                return;
            }
        }
        throw new RuntimeException(errorMessage);
    }

    private void writeVideoResponse(GenerateVideosOperation op, Path outVideo) {
        try {
            // 1) Ждём завершения LRO (Long-Running Operation) с таймаутом
            final long timeoutNanos = TimeUnit.MINUTES.toNanos(5);
            final long started = System.nanoTime();

            // каждые 3 секунды опрашиваем состояние
            while (!op.done().orElse(false)) {
                if (System.nanoTime() - started > timeoutNanos) {
                    throw new RuntimeException("Ожидание генерации видео превысило 5 минут.");
                }
                TimeUnit.SECONDS.sleep(3);

                // Опрашиваем состояние операции используя getVideosOperation
                op = client.operations.getVideosOperation(op, null);
            }

            // 2) Проверяем, что модель вернула ответ и есть хотя бы одно видео
            var respOpt = op.response();
            if (respOpt.isEmpty()) {
                throw new RuntimeException("Видео не сгенерировано: пустой ответ операции.");
            }

            var videosOpt = respOpt.get().generatedVideos();
            if (videosOpt.isEmpty() || videosOpt.get().isEmpty()) {
                throw new RuntimeException("Видео не сгенерировано: список generatedVideos пуст.");
            }

            GeneratedVideo gen = videosOpt.get().getFirst();
            var videoOpt = gen.video();
            if (videoOpt.isEmpty()) {
                throw new RuntimeException("Видео не сгенерировано: объект Video отсутствует.");
            }

            // 3) Скачиваем файл и сохраняем на диск
            // Подстраховка: преобразуем путь в абсолютный 
            outVideo = outVideo.isAbsolute() ? outVideo : root.resolve(outVideo);

            // Опционально: переименуем существующий файл с таймстампом
            rotateExisting(outVideo);

            // Скачать файл на диск
            client.files.download(videoOpt.get(), outVideo.toString(), null);

        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Переименовываем картинку/видео, перед затиранием.
     * Удобно иметь историю картинок для отладки.
     */
    private static void rotateExisting(Path file) {
        try {
            if (Files.exists(file) && Files.isRegularFile(file)) {
                String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
                String name = file.getFileName().toString();
                int dot = name.lastIndexOf('.');
                String base = (dot > 0) ? name.substring(0, dot) : name;
                String ext = (dot > 0) ? name.substring(dot) : "";
                Path rotated = file.getParent().resolve(base + "_" + ts + ext);
                Files.move(file, rotated, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            // Не критично: продолжаем без ротации, но логируем
            System.err.println("Не удалось переименовать существующий файл: " + e.getMessage());
        }
    }

    /**
     * Загружаем локальную картинку как Content Part.
     * Нужно для работы с Google Gemini API
     */
    private Part partFromLocalFile(Path path) {
        try {
            path = path.isAbsolute() ? path : root.resolve(path);
            String mime = Files.probeContentType(path);
            if (mime == null) mime = "image/jpeg"; // подстраховка
            return Part.fromBytes(Files.readAllBytes(path), mime);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Сохраняем присланную картинку как jpeg.
     * Обычно картинку присылают как image/png, поэтому ее нужно преобразовать в image/jpeg.
     */
    private void saveImageAsJpeg(Path outputPath, byte[] bytes, String mimeType) {
        try {
            outputPath = outputPath.isAbsolute() ? outputPath : root.resolve(outputPath);

            // Если картинка уже в JPEG — сохраняем как есть
            var jpegList = List.of("image/jpeg", "image/jpg");
            if (jpegList.contains(mimeType)) {
                Files.write(outputPath, bytes);
                return;
            }

            // Иначе — конвертируем в JPEG одной цепочкой Thumbnailator
            Thumbnails.of(new ByteArrayInputStream(bytes))
                    .scale(1.0)                          // без изменения размера
                    .imageType(BufferedImage.TYPE_INT_RGB) // убираем альфу (фон станет чёрным/библиотечным дефолтом)
                    .outputFormat("jpg")
                    .outputQuality(0.92f)                // качество 0..1
                    .toFile(outputPath.toFile());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
