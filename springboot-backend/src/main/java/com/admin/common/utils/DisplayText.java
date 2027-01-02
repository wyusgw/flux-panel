package com.admin.common.utils;

public final class DisplayText {
    private DisplayText() {
    }

    /** 从网页粘贴的内容可能只有不换行空格、零宽空格或 BOM，String.isBlank() 不识别这些字符。 */
    public static boolean isBlank(String text) {
        return text == null || text.codePoints().allMatch(c ->
                Character.isWhitespace(c) || Character.isSpaceChar(c) || c == 0x200B || c == 0xFEFF);
    }
}
