package cn.geelato.lang.api;

import lombok.Getter;

/**
 * @author diabl
 */

@Getter
public enum ResultCode {
    RC200(20000, "ok", "success"),
    RC500(-2, "fail", "fail");

    private final int code;
    private final String status;
    private final String message;

    ResultCode(int code, String status, String message) {
        this.code = code;
        this.status = status;
        this.message = message;
    }
}
