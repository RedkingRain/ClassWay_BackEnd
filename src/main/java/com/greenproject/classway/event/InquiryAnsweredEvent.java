package com.greenproject.classway.event;

import lombok.AllArgsConstructor;
import lombok.Getter;

@AllArgsConstructor
@Getter
public class InquiryAnsweredEvent {
    private final Integer receiverId;
    private final boolean isUpdate;
}
