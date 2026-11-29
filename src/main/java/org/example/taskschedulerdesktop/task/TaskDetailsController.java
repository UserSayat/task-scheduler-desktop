package org.example.taskschedulerdesktop.task;

import org.example.taskschedulerdesktop.shared.ui.MultiSelectField;
import org.example.taskschedulerdesktop.shared.ui.ComboSearch;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;
import org.example.taskschedulerdesktop.shared.ui.Animations;
import javafx.scene.Node;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.control.*;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import org.example.taskschedulerdesktop.access.AsyncPermissionService;
import org.example.taskschedulerdesktop.access.PermissionService;
import org.example.taskschedulerdesktop.access.ProjectTeam;
import org.example.taskschedulerdesktop.shared.ui.RightSidebar;
import org.example.taskschedulerdesktop.user.User;
import org.example.taskschedulerdesktop.shared.navigation.NavigationManager;
import org.example.taskschedulerdesktop.user.AsyncUserService;
import org.example.taskschedulerdesktop.user.Initials;
import org.example.taskschedulerdesktop.tag.TagChips;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.example.taskschedulerdesktop.shared.ui.DateFormatter.formatFull;

public class TaskDetailsController implements RightSidebar {

    public record DiscussionContext(TaskView task) {}

    private static final KeyCodeCombination SEND_COMMENT =
            new KeyCodeCombination(KeyCode.ENTER, KeyCombination.SHORTCUT_DOWN);

    private static final Logger log = LoggerFactory.getLogger(TaskDetailsController.class);
    private static final DateTimeFormatter COMMENT_TIME = DateTimeFormatter.ofPattern("dd.MM HH:mm")
            .withZone(ZoneId.systemDefault());
    private final AsyncTaskService taskService;
    private final AsyncUserService userService;
    private final AsyncPermissionService permissions;
    private final TaskDiscussion discussion;

    @FXML private ToggleButton discussionButton;
    @FXML private Button closeDiscussionButton;
    private Timeline discussionSlide;
    @FXML private StackPane discussionSlot;
    @FXML private VBox taskDetailsShell;
    @FXML private VBox taskDetailsCard;
    @FXML private VBox discussionPane;
    @FXML private VBox commentList;
    @FXML private TextArea commentInput;
    @FXML private Button sendCommentButton;

    private final Runnable discussionChanged = this::loadDiscussion;
    private boolean discussionAvailable;
    private boolean sendingComment;
    private int discussionRead;

    @FXML private Button closeButton;

    @FXML private Label taskNameLabel;
    @FXML private TextField newTaskNameLabel;

    @FXML private Label statusLabel;
    @FXML private ComboBox<String> statusComboBox;

    @FXML private Label priorityLabel;
    @FXML private ComboBox<String> priorityComboBox;

    @FXML private HBox assigneeView;
    @FXML private Label executorAvatarLabel;
    @FXML private Label executorNameLabel;
    @FXML private Label authorAvatarLabel;
    @FXML private Label authorNameLabel;
    @FXML private ComboBox<User> executorComboBox;

    @FXML private Label deadlineLabel;
    @FXML private DatePicker deadlineDatePicker;

    @FXML private FlowPane tagsFlowPane;
    @FXML private MultiSelectField<String> tagsMenu;
    private TagPicker tagPicker;

    @FXML private Label taskDescriptionLabel;
    @FXML private VBox descriptionBox;
    @FXML private TextArea descriptionTextArea;

    @FXML private Label coExecutorsLabel;
    @FXML private MultiSelectField<UUID> coExecutorsMenu;
    @FXML private Label observersLabel;
    @FXML private MultiSelectField<UUID> observersMenu;
    @FXML private Label startDateLabel;
    @FXML private DatePicker startDatePicker;

    private UserPicker coExecutorsPicker;
    private UserPicker observersPicker;

    /** Дата начала, соисполнители и наблюдатели открытой задачи; до загрузки — null. */
    private TaskExtras extras;

    /** Имена всех сотрудников, в том числе заблокированных, — для подписей. */
    private Map<UUID, String> userNames = Map.of();
    /** Все активные сотрудники. */
    private List<User> allUsers = List.of();
    /** Кто видит проект задачи; null — ещё не загружено. */
    private ProjectTeam projectTeam;

    @FXML private HBox viewActionsHBox;
    @FXML private Button acceptButton;
    @FXML private Button joinButton;
    @FXML private Button leaveButton;

    @FXML private Button editButton;
    @FXML private HBox editActionsHBox;
    @FXML private Button saveEditedTaskButton;
    @FXML private Button cancelEditButton;

    @FXML private Button deleteButton;
    @FXML private VBox confirmDeletePanelVBox;
    @FXML private Button confirmDeleteButton;
    @FXML private Button cancelDeleteButton;

    private TaskView contextTask;
    private boolean editMode = false;

    /** Права на открытую задачу; до проверки — никаких. */
    private PermissionService.TaskRights rights = PermissionService.TaskRights.NONE;

    public TaskDetailsController(AsyncTaskService taskService, AsyncUserService userService,
                                 AsyncPermissionService permissions, TaskDiscussion discussion) {
        this.taskService = taskService;
        this.userService = userService;
        this.permissions = permissions;
        this.discussion = discussion;
    }

    @FXML
    public void initialize() {
        taskDetailsShell.prefWidthProperty().bind(taskDetailsCard.prefWidthProperty().add(discussionSlot.prefWidthProperty()));
        Animations.clipToBounds(discussionSlot);
        discussionButton.setOnAction(event -> showDiscussionPane(discussionButton.isSelected()));
        closeDiscussionButton.setOnAction(event -> {
            showDiscussionPane(false);
            discussionButton.requestFocus();
        });
        discussionPane.sceneProperty().addListener((observable, oldScene, scene) -> watchDiscussion());
        commentInput.textProperty().addListener((observable, oldText, newText) -> updateCommentInput());
        sendCommentButton.setOnAction(event -> sendComment());
        commentInput.addEventFilter(KeyEvent.KEY_PRESSED, this::handleCommentShortcut);
        updateCommentInput();
        // Поиск вводом с клавиатуры
        ComboSearch.install(executorComboBox);
        log.info("initialize()");

        for (TaskStatus status : TaskStatus.values()) {
            statusComboBox.getItems().add(status.getDisplayName());
        }

        for (TaskPriority priority : TaskPriority.values()) {
            priorityComboBox.getItems().add(priority.getDisplayName());
        }

        coExecutorsPicker = new UserPicker(coExecutorsMenu, "Нет соисполнителей");
        tagPicker = new TagPicker(tagsMenu, "Без тегов");
        observersPicker = new UserPicker(observersMenu, "Нет наблюдателей");

        userService.findActiveUsers(
                users -> {
                    allUsers = users;
                    executorComboBox.getItems().setAll(users);
                    userNames = users.stream().collect(Collectors.toMap(User::getId, User::getName));
                    showExtras();
                },
                error -> NavigationManager.showToast("Ошибка загрузки сотрудников", "error")
        );

        closeButton.setOnAction(event -> {
            log.debug("Close right sidebar");
            NavigationManager.closeRightSidebar();
        });

        acceptButton.setOnAction(event -> {
            if (contextTask != null) {
                taskService.takeTask(contextTask.id(),
                        updated -> { afterAssignmentChange(updated); NavigationManager.showToast("Задача в работе", "success"); },
                        error -> NavigationManager.showToast("Не удалось взять задачу в работу", "error"));
            }
        });
        joinButton.setOnAction(event -> {
            if (contextTask != null) {
                taskService.joinTask(contextTask.id(),
                        updated -> { afterAssignmentChange(updated); NavigationManager.showToast("Вы соисполнитель задачи", "success"); },
                        error -> NavigationManager.showToast("Не удалось присоединиться к задаче", "error"));
            }
        });
        leaveButton.setOnAction(event -> {
            if (contextTask != null) {
                taskService.leaveTask(contextTask.id(),
                        updated -> { afterAssignmentChange(updated); NavigationManager.showToast("Вы отказались от задачи", "success"); },
                        error -> NavigationManager.showToast("Не удалось отказаться от задачи", "error"));
            }
        });

        editButton.setOnAction(event -> {
            log.debug("Click on edit button");

            if (contextTask == null) {
                log.warn("contextTask = null");
                return;
            }

            enterEditMode();
//            log.info("Open edit sidebar for task: {}", contextTask.title());
//            NavigationManager.openRightSidebar(Routes.EDIT_TASK_RIGHT_SIDEBAR, contextTask);
        });

        saveEditedTaskButton.setOnAction(event -> {
            LocalDate deadline = deadlineDatePicker.getValue();
            LocalDate startDate = startDatePicker.getValue();
            if (startDate != null && deadline != null && deadline.isBefore(startDate)) {
                NavigationManager.showToast("Дедлайн раньше даты начала", "info");
                return;
            }
            // Исполнитель меняет только статус — срок он не выбирает
            if (deadline == null && rights.canEdit()) {
                NavigationManager.showToast("Выберите дату!", "info");
                return;
            }
            // Прошедший дедлайн можно оставить как есть, но нельзя поставить заново
            if (deadline.isBefore(LocalDate.now()) && !deadline.equals(contextTask.deadline())) {
                NavigationManager.showToast("Дедлайн истек! Выберете корректную дату!", "info");
                return;
            }
            if (newTaskNameLabel.getText().isBlank()) {
                NavigationManager.showToast("Введите название задачи", "info");
                return;
            }

            User executor = executorComboBox.getValue();
            TaskEdit edit = new TaskEdit(
                    contextTask.id(),
                    newTaskNameLabel.getText(),
                    blankToNull(descriptionTextArea.getText()),
                    TaskStatus.fromString(statusComboBox.getValue()),
                    TaskPriority.fromString(priorityComboBox.getValue()),
                    deadline,
                    executor != null ? executor.getId() : contextTask.responsibleId(),
                    tagPicker.selected(),
                    extras == null ? null
                            : new TaskExtras(startDate, coExecutorsPicker.selected(), observersPicker.selected()));

            taskService.updateTask(
                    edit,
                    updated -> {
                        contextTask = updated;
                        exitEditMode();
                        loadExtras();
                        NavigationManager.showToast("Данные обновлены", "success");
                    },
                    error -> {
                        exitEditMode();
                        NavigationManager.showToast(error instanceof IllegalArgumentException
                                ? error.getMessage() : "Возникла ошибка при обновлении данных", "error");
                    });
        });

        cancelEditButton.setOnAction(event -> {
            exitEditMode();
        });

        deleteButton.setOnAction(event -> {
            log.debug("Click on delete button");

            log.info("Open delete panel for task: {}", contextTask.title());
            deleteButton.setVisible(false);
            deleteButton.setManaged(false);

            confirmDeletePanelVBox.setVisible(true);
            confirmDeletePanelVBox.setManaged(true);

        });

        confirmDeleteButton.setOnAction(event -> {
            taskService.deleteTask(
                    contextTask,
                    () -> {
                        NavigationManager.closeRightSidebar();
                        NavigationManager.showToast("Задача удалена!", "info");
                    },
                    error -> NavigationManager.showToast("Не удалось удалить", "error")
            );
        });

        cancelDeleteButton.setOnAction(event -> {
            resetDeleteUI();
        });
    }

    @Override
    public void setContext(Object context) {
        log.info("setContext()");
        log.debug("context = {}", context);

        boolean openDiscussion = context instanceof DiscussionContext;
        Object taskContext = openDiscussion ? ((DiscussionContext) context).task() : context;
        if (!(taskContext instanceof TaskView task)) {
            log.error("Expected TaskView, received: {}", context.getClass().getSimpleName());
            throw new IllegalArgumentException();
        }

        this.contextTask = task;
        log.info("context saved: {}", contextTask.title());
        exitEditMode();
        updateUI();
        loadRights();
        loadExtras();
        loadProjectTeam();
        showDiscussionPane(openDiscussion);
        watchDiscussion();
    }

    private void showDiscussionPane(boolean open) {
        double width = discussionPane.prefWidth(-1);
        double from = discussionSlot.getPrefWidth();
        if (discussionSlide != null) {
            discussionSlide.stop();
            discussionSlide = null;
        }
        discussionButton.setSelected(open);
        show(closeDiscussionButton, open);
        discussionSlot.setDisable(!open);
        double to = open ? width : 0;
        if (discussionPane.getScene() != null && Animations.enabled() && width > 0 && Math.abs(to - from) > 1) {
            double duration = (open ? 220 : 260) * Math.abs(to - from) / width;
            discussionSlide = new Timeline(new KeyFrame(Duration.millis(duration),
                    new KeyValue(discussionSlot.prefWidthProperty(), to,
                            open ? Interpolator.EASE_OUT : Interpolator.EASE_IN)));
            discussionSlide.setOnFinished(event -> discussionSlide = null);
            discussionSlide.play();
        } else {
            discussionSlot.setPrefWidth(to);
        }
    }

    private void updateTitleMode() {
        show(taskNameLabel, !editMode);
        show(newTaskNameLabel, editMode);
    }

    private void watchDiscussion() {
        if (contextTask != null && discussionPane.getScene() != null) {
            discussion.watch(contextTask.id(), discussionChanged);
            loadDiscussion();
        } else {
            discussion.unwatch(discussionChanged);
        }
    }

    private void loadDiscussion() {
        UUID taskId = contextTask.id();
        int request = ++discussionRead;
        runDiscussion(() -> discussion.read(taskId), snapshot -> {
            if (request == discussionRead && discussionPane.getScene() != null) {
                showDiscussion(snapshot);
            }
        }, () -> {
            if (request == discussionRead && discussionPane.getScene() != null) {
                discussionAvailable = false;
                updateCommentInput();
                commentList.getChildren().setAll(new Label("Не удалось загрузить обсуждение"));
            }
        });
    }

    private void showDiscussion(TaskDiscussion.Snapshot snapshot) {
        discussionButton.setText(snapshot.available() ? "Комментарии · " + snapshot.entries().size() : "Комментарии");
        discussionAvailable = snapshot.available();
        updateCommentInput();
        if (snapshot.entries().isEmpty()) {
            Label empty = new Label(snapshot.available() ? "Комментариев пока нет" : "Обсуждение недоступно");
            empty.getStyleClass().add("comment-status");
            commentList.getChildren().setAll(empty);
            return;
        }
        commentList.getChildren().setAll(snapshot.entries().stream()
                .map(entry -> commentRow(entry, snapshot.viewerId())).toList());
    }

    private Node commentRow(TaskDiscussion.Entry entry, UUID viewerId) {
        TaskDiscussion.Comment comment = entry.comment();
        Label author = new Label(comment.authorName() == null ? "Вы" : comment.authorName());
        author.getStyleClass().add("comment-author");
        Label status = new Label(switch (entry.state()) {
            case PENDING -> "Ожидает отправки";
            case REJECTED -> "Сервер отклонил комментарий";
            case PUBLISHED -> COMMENT_TIME.format(comment.createdAt());
        });
        status.getStyleClass().add("comment-status");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        author.setWrapText(true);
        author.setMinWidth(0);
        status.setWrapText(true);
        status.setMinWidth(0);
        HBox heading = new HBox(8, author, spacer, status);
        heading.setAlignment(Pos.TOP_LEFT);
        Label text = new Label(comment.text());
        text.setWrapText(true);
        text.setMaxWidth(Double.MAX_VALUE);
        text.getStyleClass().add("detail-desc");
        VBox row = new VBox(4, heading, text);
        HBox.setHgrow(row, Priority.ALWAYS);
        row.getStyleClass().add("comment-card");
        row.setMinWidth(0);
        boolean own = viewerId.equals(comment.authorId());
        if (own) {
            MenuItem delete = new MenuItem("Удалить комментарий");
            ContextMenu menu = new ContextMenu(delete);
            menu.getStyleClass().add("comment-menu");
            row.setOnContextMenuRequested(event -> {
                showCommentMenu(menu, row);
                event.consume();
            });
            delete.setOnAction(event -> runDiscussion(() -> {
                discussion.enqueueDelete(entry.taskId(), comment.id());
                return null;
            }, ignored -> loadDiscussion(),
                    () -> NavigationManager.showToast("Не удалось удалить комментарий", "error")));
        }
        HBox aligned = new HBox(row);
        aligned.setAlignment(own ? Pos.TOP_RIGHT : Pos.TOP_LEFT);
        aligned.setPadding(own ? new Insets(0, 0, 0, 32) : new Insets(0, 32, 0, 0));
        return aligned;
    }

    private void showCommentMenu(ContextMenu menu, Node card) {
        Bounds bounds = card.localToScreen(card.getLayoutBounds());
        if (bounds == null) {
            return;
        }
        var scene = card.getScene();
        var window = scene.getWindow();
        double left = window.getX() + scene.getX();
        double top = window.getY() + scene.getY();
        double right = left + scene.getWidth();
        double bottom = top + scene.getHeight();

        menu.show(card, bounds.getMaxX(), bounds.getMaxY());
        double x = bounds.getMaxX() - menu.getWidth();
        double y = bounds.getMaxY() + 4;
        if (y + menu.getHeight() > bottom) {
            y = bounds.getMinY() - menu.getHeight() - 4;
        }
        menu.setX(Math.clamp(x, left, Math.max(left, right - menu.getWidth())));
        menu.setY(Math.clamp(y, top, Math.max(top, bottom - menu.getHeight())));
    }

    private void handleCommentShortcut(KeyEvent event) {
        if (SEND_COMMENT.match(event)) {
            event.consume();
            sendCommentButton.fire();
        }
    }

    private void sendComment() {
        UUID taskId = contextTask.id();
        String text = commentInput.getText();
        sendingComment = true;
        updateCommentInput();
        runDiscussion(() -> {
            discussion.enqueue(taskId, text);
            return null;
        }, ignored -> {
            sendingComment = false;
            commentInput.clear();
            updateCommentInput();
            loadDiscussion();
        }, () -> {
            sendingComment = false;
            updateCommentInput();
            NavigationManager.showToast("Не удалось сохранить комментарий", "error");
        });
    }

    private void updateCommentInput() {
        String text = commentInput.getText();
        commentInput.setDisable(!discussionAvailable || sendingComment);
        sendCommentButton.setDisable(!discussionAvailable || sendingComment || text.isBlank()
                || text.strip().length() > TaskDiscussion.MAX_LENGTH);
    }

    private <T> void runDiscussion(Callable<T> work, Consumer<T> success, Runnable failure) {
        Task<T> operation = new Task<>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
        operation.setOnSucceeded(event -> success.accept(operation.getValue()));
        operation.setOnFailed(event -> {
            log.warn("Discussion operation failed", operation.getException());
            failure.run();
        });
        Thread.startVirtualThread(operation);
    }

    private void loadProjectTeam() {
        projectTeam = null;
        TaskView task = contextTask;
        permissions.projectTeam(task.projectId(), team -> {
            if (task == contextTask) {
                projectTeam = team;
            }
        });
    }

    /**
     * Кого можно выбрать исполнителем и соисполнителем: участников проекта, кроме наблюдателей (API.md, 8.7),
     * и тех, кто уже исполняет задачу, — чтобы их можно было оставить или снять.
     */
    private List<User> assigneeCandidates() {
        Set<UUID> current = new HashSet<>();
        if (contextTask.responsibleId() != null) {
            current.add(contextTask.responsibleId());
        }
        if (extras != null) {
            current.addAll(extras.coExecutorIds());
        }
        return candidates(projectTeam == null ? null : projectTeam.assignable(), current);
    }

    /** Наблюдателем — любого участника проекта, администратора и тех, кто уже наблюдает. */
    private List<User> observerCandidates() {
        return candidates(projectTeam == null ? null : projectTeam.observers(),
                extras != null ? extras.observerIds() : List.of());
    }

    private List<User> candidates(Set<UUID> team, Collection<UUID> current) {
        if (team == null) {
            return allUsers; // состав ещё загружается; лишнего не пропустит проверка при сохранении
        }
        Set<UUID> allowed = new HashSet<>(team);
        allowed.addAll(current);
        return allUsers.stream().filter(user -> allowed.contains(user.getId())).toList();
    }

    @Override
    public void updateUI() {
        log.debug("updateUI()");

        if (contextTask == null) {
            log.warn("contextTask = null, skip");
            return;
        }

        log.debug("projectName: {}", contextTask.projectId());
        log.debug("taskName: {}", contextTask.title());
        log.debug("status: {}", contextTask.status());
        log.debug("priority: {}", contextTask.priority().getDisplayName());
        taskNameLabel.setText(contextTask.title());
        statusLabel.setText(contextTask.status().getDisplayName());
        PriorityBadge.apply(priorityLabel, contextTask.priority());
        executorAvatarLabel.setText(Initials.of(contextTask.responsibleName()));
        executorNameLabel.setText(contextTask.responsibleName() != null ? contextTask.responsibleName() : "Не назначен");
        authorAvatarLabel.setText(Initials.of(contextTask.creatorName()));
        authorNameLabel.setText(authorText(contextTask));
        deadlineLabel.setText(formatFull(contextTask.deadline()));
        updateTags();
        boolean hasDescription = contextTask.description() != null && !contextTask.description().isBlank();
        taskDescriptionLabel.setText(hasDescription ? contextTask.description() : "Описания нет");

        log.info("UI updated");
    }

    /** «Мария Волкова · 28 окт.» — кто и когда создал задачу. */
    private static String authorText(TaskView task) {
        String name = task.creatorName() != null ? task.creatorName() : "Неизвестно";
        if (task.createdAt() == null) {
            return name;
        }
        return name + " · " + org.example.taskschedulerdesktop.shared.ui.DateFormatter.formatShort(task.createdAt().atZone(java.time.ZoneId.systemDefault()).toLocalDate());
    }

    private void afterAssignmentChange(TaskView updated) {
        contextTask = updated;
        updateUI();
        loadExtras();
        loadRights();
    }

    private void loadExtras() {
        taskService.findTaskExtras(contextTask.id(), loaded -> {
            extras = loaded;
            showExtras();
        }, error -> log.error("Task extras loading error", error));
    }

    private void showExtras() {
        if (extras == null) {
            return;
        }
        coExecutorsLabel.setText(names(extras.coExecutorIds(), "Нет"));
        observersLabel.setText(names(extras.observerIds(), "Нет"));
        startDateLabel.setText(extras.startDate() != null ? formatFull(extras.startDate()) : "—");
    }

    private String names(List<UUID> ids, String empty) {
        if (ids.isEmpty()) {
            return empty;
        }
        return ids.stream().map(id -> userNames.getOrDefault(id, "Неактивный сотрудник")).collect(Collectors.joining(", "));
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static void show(Node node, boolean visible) {
        node.setVisible(visible);
        node.setManaged(visible);
    }

    /** Поля «Описание», «Начало», «Соисполнители», «Наблюдатели»: просмотр или правка. */
    private void showEditExtras(boolean editing) {
        show(assigneeView, !editing);
        show(descriptionBox, !editing);
        show(descriptionTextArea, editing);
        show(startDateLabel, !editing);
        show(startDatePicker, editing);
        show(coExecutorsLabel, !editing);
        show(coExecutorsMenu, editing);
        show(observersLabel, !editing);
        show(observersMenu, editing);
    }

    private void updateTags() {
        TagChips.fill(tagsFlowPane, contextTask.tagNames());
    }

    /**
     * «Изменить» видят те, кто может менять задачу целиком или только её статус (исполнители),
     * «Удалить» — только первые (API.md, 8.7).
     */
    private void loadRights() {
        applyRights(PermissionService.TaskRights.NONE);
        permissions.taskRights(contextTask.id(), this::applyRights);
    }

    private void applyRights(PermissionService.TaskRights taskRights) {
        this.rights = taskRights;
        editButton.setVisible(taskRights.canChangeStatus());
        editButton.setManaged(taskRights.canChangeStatus());
        // «Взять в работу» — свободная задача или новая задача, где пользователь ответственный
        boolean open = contextTask.status() != TaskStatus.DONE;
        boolean canTake = contextTask.status() == TaskStatus.NEW && (taskRights.canTake() || taskRights.responsible());
        acceptButton.setVisible(canTake);
        acceptButton.setManaged(canTake);
        joinButton.setVisible(open && taskRights.canJoin());
        joinButton.setManaged(open && taskRights.canJoin());
        leaveButton.setVisible(open && taskRights.canLeave());
        leaveButton.setManaged(open && taskRights.canLeave());
        if (!taskRights.canEdit()) {
            resetDeleteUI();
        }
        deleteButton.setVisible(taskRights.canEdit());
        deleteButton.setManaged(taskRights.canEdit());
    }

    private void resetDeleteUI() {
        confirmDeletePanelVBox.setVisible(false);
        confirmDeletePanelVBox.setManaged(false);

        deleteButton.setVisible(rights.canEdit());
        deleteButton.setManaged(rights.canEdit());
    }

    private void enterEditMode() {
        editMode = true;

        updateTitleMode();
        statusLabel.setVisible(false);
        statusLabel.setManaged(false);
        priorityLabel.setVisible(false);
        priorityLabel.setManaged(false);
        deadlineLabel.setVisible(false);
        deadlineLabel.setManaged(false);
        executorAvatarLabel.setVisible(false);
        executorAvatarLabel.setManaged(false);
        executorNameLabel.setVisible(false);
        executorNameLabel.setManaged(false);
        tagsFlowPane.setVisible(false);
        tagsFlowPane.setManaged(false);
        viewActionsHBox.setVisible(false);
        viewActionsHBox.setManaged(false);

        statusComboBox.setVisible(true);
        statusComboBox.setManaged(true);
        priorityComboBox.setVisible(true);
        priorityComboBox.setManaged(true);
        deadlineDatePicker.setVisible(true);
        deadlineDatePicker.setManaged(true);
        executorComboBox.setVisible(true);
        executorComboBox.setManaged(true);
        tagsMenu.setVisible(true);
        tagsMenu.setManaged(true);
        editActionsHBox.setVisible(true);
        editActionsHBox.setManaged(true);

        newTaskNameLabel.setText(contextTask.title());
        statusComboBox.setValue(contextTask.status().getDisplayName());
        priorityComboBox.setValue(contextTask.priority().getDisplayName());
        deadlineDatePicker.setValue(contextTask.deadline());
        executorComboBox.getItems().setAll(assigneeCandidates());
        executorComboBox.setValue(executorComboBox.getItems().stream()
                .filter(user -> user.getId().equals(contextTask.responsibleId()))
                .findFirst()
                .orElse(null));
        // Теги — выбором из существующих; пока список грузится, видны текущие теги задачи
        List<String> current = contextTask.tagNames();
        tagPicker.show(List.of(), current);
        taskService.findTagNames(names -> tagPicker.show(names, current), error -> { });
        descriptionTextArea.setText(contextTask.description());
        showEditExtras(true);
        if (extras != null) {
            startDatePicker.setValue(extras.startDate() != null || !rights.canEdit() ? extras.startDate()
                    : TaskServiceImpl.defaultStartDate(contextTask.deadline(), LocalDate.now()));
            coExecutorsPicker.show(executorComboBox.getItems(), Set.copyOf(extras.coExecutorIds()), userNames);
            observersPicker.show(observerCandidates(), Set.copyOf(extras.observerIds()), userNames);
        }

        boolean statusOnly = !rights.canEdit();
        descriptionTextArea.setDisable(statusOnly);
        startDatePicker.setDisable(statusOnly || extras == null);
        coExecutorsMenu.setDisable(statusOnly || extras == null);
        observersMenu.setDisable(statusOnly || extras == null);
        newTaskNameLabel.setDisable(statusOnly);
        priorityComboBox.setDisable(statusOnly);
        deadlineDatePicker.setDisable(statusOnly);
        executorComboBox.setDisable(statusOnly);
        tagsMenu.setDisable(statusOnly);
    }

    private void exitEditMode() {
        editMode = false;

        updateTitleMode();
        statusLabel.setVisible(true);
        statusLabel.setManaged(true);
        priorityLabel.setVisible(true);
        priorityLabel.setManaged(true);
        deadlineLabel.setVisible(true);
        deadlineLabel.setManaged(true);
        executorAvatarLabel.setVisible(true);
        executorAvatarLabel.setManaged(true);
        executorNameLabel.setVisible(true);
        executorNameLabel.setManaged(true);
        tagsFlowPane.setVisible(true);
        tagsFlowPane.setManaged(true);
        viewActionsHBox.setVisible(true);
        viewActionsHBox.setManaged(true);

        statusComboBox.setVisible(false);
        statusComboBox.setManaged(false);
        priorityComboBox.setVisible(false);
        priorityComboBox.setManaged(false);
        deadlineDatePicker.setVisible(false);
        deadlineDatePicker.setManaged(false);
        executorComboBox.setVisible(false);
        executorComboBox.setManaged(false);
        tagsMenu.setVisible(false);
        tagsMenu.setManaged(false);
        editActionsHBox.setVisible(false);
        editActionsHBox.setManaged(false);
        showEditExtras(false);

        updateUI();
    }
}
