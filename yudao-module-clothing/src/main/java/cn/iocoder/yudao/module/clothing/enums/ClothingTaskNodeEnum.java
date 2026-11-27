package cn.iocoder.yudao.module.clothing.enums;

import lombok.Getter;
import java.util.Arrays;
import java.util.List;

/** 业务页面与 BPM 节点的稳定映射，不定义流程先后顺序。 */
@Getter
public enum ClothingTaskNodeEnum {
    STYLING_OUTPUT("styling_output", "AI搭配方案输出", "clothing:ai-matching-output:query"),
    STYLING_REVIEW("styling_review", "AI搭配方案审核", "clothing:ai-matching-review:query"),
    IMAGE_DISPATCH("image_dispatch", "AI图片生成任务分发", "clothing:ai-image-task-dispatch:query"),
    MODEL_IMAGE_GENERATE("model_image_generate", "AI图片生成任务(模特图)", "clothing:ai-model-image-task:query", "AI图片生成任务（模特图）"),
    MODEL_IMAGE_REVIEW("model_image_review", "AI图片审核任务(模特图)", "clothing:ai-model-image-review-task:query", "AI图片审核任务（模特图）"),
    ACTION_IMAGE_GENERATE("action_image_generate", "AI图片生成任务(动作图)", "clothing:ai-action-image-task:query", "AI图片生成任务（动作图）"),
    ACTION_IMAGE_REVIEW("action_image_review", "AI图片审核任务(动作图)", "clothing:ai-action-image-review-task:query", "AI图片审核任务（动作图）"),
    RETOUCH_DISPATCH("retouch_dispatch", "修图任务分发", "clothing:retouch-task-dispatch:query"),
    RETOUCH("retouch", "修图", "clothing:retouch:query"),
    RETOUCH_REVIEW("retouch_review", "修图审核", "clothing:retouch-review:query"),
    PAGE_DISPATCH("page_dispatch", "页面制作任务分发", "clothing:page-production-task-dispatch:query"),
    PAGE_MAKE("page_make", "页面制作", "clothing:page-production:query"),
    PAGE_REVIEW("page_review", "页面审核", "clothing:page-review:query"),
    LISTING_DISPATCH("listing_dispatch", "页面上新任务分发", "clothing:page-listing-task-dispatch:query", "上新任务分发"),
    LISTING("listing", "上新", "clothing:page-listing:query", "页面上新"),
    SAMPLE_DELIVERY("sample_delivery", "样衣交付", "clothing:sample-delivery:query"),
    SAMPLE_CONFIRM("sample_confirm", "确认样衣", "clothing:sample-confirm:query");

    private final String key;
    private final String name;
    private final String queryPermission;
    private final List<String> legacyNames;

    ClothingTaskNodeEnum(String key, String name, String queryPermission, String... aliases) {
        this.key = key;
        this.name = name;
        this.queryPermission = queryPermission;
        this.legacyNames = java.util.stream.Stream.concat(java.util.stream.Stream.of(name), Arrays.stream(aliases)).toList();
    }

    public boolean isLegacySample() {
        return this == SAMPLE_DELIVERY || this == SAMPLE_CONFIRM;
    }

    public static ClothingTaskNodeEnum fromKey(String key) {
        return Arrays.stream(values()).filter(node -> node.key.equals(key)).findFirst().orElse(null);
    }

    public static ClothingTaskNodeEnum fromName(String name) {
        return Arrays.stream(values()).filter(node -> node.legacyNames.contains(name)).findFirst().orElse(null);
    }
}
