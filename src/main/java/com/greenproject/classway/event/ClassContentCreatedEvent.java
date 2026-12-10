package com.greenproject.classway.event;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.List;

@AllArgsConstructor
@Getter
public class ClassContentCreatedEvent {
    private final Integer classId;
    private final List<Integer> receiverIds;
    private final String title;
    private final String linkUrl;
}