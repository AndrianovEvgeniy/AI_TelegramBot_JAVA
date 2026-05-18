package com.javarush.halloween;

//import com.google.protobuf.Message;

import org.telegram.telegrambots.meta.api.objects.message.Message;
import io.github.cdimascio.dotenv.Dotenv;
import org.telegram.telegrambots.longpolling.TelegramBotsLongPollingApplication;
import org.telegram.telegrambots.meta.api.objects.photo.PhotoSize;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

public class HalloweenBoltApp extends SimpleTelegramBot {
    private final AIService aiService = new AIService();
    private AppMode appMode;
    private String imageType = "create_anime";
    private ArrayList<Path> imageList = new ArrayList<>();

    public HalloweenBoltApp(String token) {
        super(token);
    }


    //TODO: основной функционал бота будем писать тут

    public void onMessage() {
        if (appMode == AppMode.CREATE) {
            imageMessage();
        } else if (appMode == AppMode.EDIT) {
            editMessage();
        } else {
            String messageText = getMessageText();
            sendTextMessage("Привет");
            sendTextMessage("Как дела, *дружище*?");
            String answer = aiService.askForAnswer(messageText);
            sendTextMessage("Ответ на твой вопрос: " + answer);
        }
    }

    private void savePhoto() {
        PhotoSize photo = getMessagePhotoList().getLast();
        String fileId = photo.getFileId();
        String userId = getCurrentChatId();
        Path photoPath = Path.of("users", userId, "photo.jpg");
        downloadTelegramFile(fileId, photoPath);
        sendTextMessage("Фото подготовленно к работе");
    }

    private void mergeCommand() {
        appMode = AppMode.MERGE;
        imageList.clear();
        sendPhotoMessage("merge");
        String text = loadMessage("merge");
        sendTextButtonsMessage(text,
                    "merge_join", "Просто объединить картинки",
                "merge_first", "Добавить всех на первую картинку",
                "merge_last", "Добавить всех на последнюю картинку"
                );
    }

    private void mergeAddPhoto() {
        PhotoSize photo = getMessagePhotoList().getLast();
        String fileId = photo.getFileId();
        String userId = getCurrentChatId();

        int count = imageList.size() + 1;
        Path photoPath = Path.of("users", userId, "photo" + count +".jpg");
        downloadTelegramFile(fileId, photoPath);
        imageList.add(photoPath);
        sendTextMessage(count + "Фото подготовленно к работе");
    }

    private void onPhoto() {
        if(appMode == AppMode.MERGE){
            mergeAddPhoto();
        } else{
            savePhoto();
        }
    }

    private void mergeButtonCallback() {
        if(imageList.size() < 2){
            sendTextMessage("Сначала загрузите ваше фото");
            return;
        }
        String userId = getCurrentChatId();
        Path resultPath = Path.of("users", userId, "result.jpg");
        String buttonKey = getButtonKey();
        String prompt = loadPrompt(buttonKey);
        aiService.mergeImages(imageList, prompt, resultPath);
        sendPhotoMessage(resultPath);
    }

    private void partyCommand() {
        appMode = AppMode.PARTY;
        sendPhotoMessage("party");
        String message = loadMessage("party");
        sendTextButtonsMessage(message,
                "party_image1", "🐺 Лунное затмение (оборотень)",
                "party_image2", "🦇 Проклятое зеркало (вампир)",
                "party_image3", "🔮 Ведьмин круг (дым и руны)",
                "party_image4", "🧟 Гниение времени (зомби)",
                "party_image5", "😈 Призыв демона (демон)"
                );
    }

    private void partyButtonCallback() {
        String userId = getCurrentChatId();
        Path photoPath = Path.of("users", userId, "photo.jpg");
        Path resultPath = Path.of("users", userId, "result.jpg");

        if(!Files.exists(root.resolve(photoPath))){
            sendTextMessage("Сначала загрузите ваше фото");
            return;
        }
        String buttonKey = getButtonKey();
        String prompt = loadPrompt(buttonKey);

        aiService.editImage(photoPath, prompt, resultPath);
        sendPhotoMessage(resultPath);
    }

    private void videoCommand() {
        appMode = AppMode.VIDEO;
        sendPhotoMessage("video");
        String text = loadMessage("video");
        sendTextButtonsMessage(text,
                "video1", "🌕 Лунное затмение (оборотень)",
                "video2", "🩸 Проклятое зеркало (вампир)",
                "video3", "🧙‍♀️ Ведьмин круг (дым и руны)",
                "video4", "🧟 Гниение времени (зомби)",
                "video5", "😈 Пентаграмма призыва (демон)"
        );
    }

    private void videoButtonCallback() {
        String userId = getCurrentChatId();
        Path photoPath = Path.of("users/" +userId + "/photo.jpg");
        Path videoPath = Path.of("users/" + userId + "/video.mp4");

        if(!Files.exists(root.resolve(photoPath))){
            sendTextMessage("Сначала загрузите ваше фото");
            return;
        }
        String buttonKey = getButtonKey();
        String prompt = loadPrompt(buttonKey);
        sendTextMessage("Генерация видео займет около 20 секунд");

        aiService.videoFromTextAndImage(photoPath, prompt, videoPath);
        sendVideoMessage(videoPath);
    }

    private void imageMessage() {
        String text = getMessageText();
        String userId = getCurrentChatId();
        Path path = Path.of("users", userId, "photo.jpg");
        String prompt = loadPrompt(imageType);

        aiService.createImage(prompt + text, path);
        sendPhotoMessage(path);
    }

    public void editCommand() {
        appMode = AppMode.EDIT;
        sendPhotoMessage("edit");
        String text = loadMessage("edit");
        sendTextMessage(text);
    }

    private void editMessage() {
        String text = getMessageText();
        String userId = getCurrentChatId();
        Path path = Path.of("users", userId, "photo.jpg");
        if(!Files.exists(root.resolve(path))){
            sendTextMessage("Сначала загрузите или создайте картинку");
            return;
        }

        String prompt = loadPrompt("edit");
        aiService.editImage(path, prompt + text, path);
        sendPhotoMessage(path);
    }

    public void startCommand() {
        appMode = AppMode.MAIN;
        String currentChatId = getCurrentChatId();
        createUserDir(currentChatId);

        hideMainMenu();
        showMainMenu(
                "start", "🧟‍♂️ Главное меню бота",
                "image", "⚰️ Создаем картинку",
                "edit", "🧙‍♂️ Изменяем картинку",
                "merge", "🕷️ Объединяем картинки",
                "party", "🎃 Фото для Halloween-вечеринки",
                "video", "🎬☠️ Страшное Halloween-видео из фото"
        );
        String loadMessage = loadMessage("main");
        sendPhotoMessage("main");
        sendTextMessage(loadMessage);
    }

    public void imageCommand() {
        String text = loadMessage("create");
        sendPhotoMessage("create");
        appMode = AppMode.CREATE;
        sendTextButtonsCheckMessage(text, imageType,
                "create_anime", "Аниме",
                "create_photo", "Фото"
        );
    }

    public void imageButtonCallback() {
        imageType = getButtonKey();
        String text = loadMessage("create");
        Message message = getButtonMessage();
        updateMessage(message, text, imageType,
                "create_anime", "Аниме",
                "create_photo", "Фото"
        );
    }

    @Override
    public void onInitialize() {
        //TODO: и еще немного тут
        addCommandHandler("start", this::startCommand);
        addCommandHandler("image", this::imageCommand);
        addCommandHandler("edit", this::editCommand);
        addCommandHandler("merge", this::mergeCommand);
        addCommandHandler("party", this::partyCommand);
        addCommandHandler("video", this::videoCommand);

        addMessageTextHandler(this::onMessage);
        addMessagePhotoHandler(this::onPhoto);
        addButtonHandler("^create_.*", this::imageButtonCallback);
        addButtonHandler("^merge_.*", this::mergeButtonCallback);
        addButtonHandler("^party.*", this::partyButtonCallback);
        addButtonHandler("^video.*", this::videoButtonCallback);
    }


    enum AppMode {
        MAIN, CREATE, EDIT, MERGE, PARTY, VIDEO
    }

    // Создаем Telegram-бота
    public static void main(String[] args) throws TelegramApiException {
        Dotenv env = Dotenv.configure().ignoreIfMissing().load();
        String telegramToken = env.get("TELEGRAM_TOKEN");

        var botsApplication = new TelegramBotsLongPollingApplication();
        botsApplication.registerBot(telegramToken, new HalloweenBoltApp(telegramToken));
    }
}
