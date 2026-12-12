package bots.web;

public class Failure extends RuntimeException {
    public final int status;
    public final String code;

    public Failure(int status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    public static Failure invalid() {
        return new Failure(400, "VALIDATION_ERROR");
    }

    public static Failure unauthorized() {
        return new Failure(401, "AUTHENTICATION_FAILED");
    }

    public static Failure missing() {
        return new Failure(404, "RESOURCE_NOT_FOUND");
    }

    public static Failure unavailable() {
        return new Failure(503, "INTEGRATION_UNAVAILABLE");
    }
}
