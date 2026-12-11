package com.gamenews.reports;

import com.gamenews.auth.AccountSuspendedException;
import com.gamenews.common.api.ApiException;
import com.gamenews.auth.UserAccount;
import com.gamenews.auth.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class ModerationUsers {
    private final UserRepository users;
    ModerationUsers(UserRepository users) { this.users = users; }

    UserAccount lockTarget(long targetId, long actorId) {
        var locked = users.lockTargetAndAdmins(targetId, UserAccount.Role.ADMIN);
        var actor = locked.stream().filter(user -> user.getId() == actorId && user.getRole() == UserAccount.Role.ADMIN)
            .findFirst().orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "관리자 권한이 필요합니다."));
        if (actor.getStatus() != UserAccount.Status.ACTIVE) throw new AccountSuspendedException(actor);
        return locked.stream().filter(user -> user.getId() == targetId).findFirst()
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "회원을 찾을 수 없습니다."));
    }

    void suspend(UserAccount user, long actorId, String reason) {
        if (user.getStatus() != UserAccount.Status.ACTIVE) throw conflict("이미 정지된 계정입니다.");
        if (user.getRole() == UserAccount.Role.ADMIN) {
            long activeAdmins = users.lockTargetAndAdmins(user.getId(), UserAccount.Role.ADMIN).stream()
                .filter(account -> account.getRole() == UserAccount.Role.ADMIN && account.getStatus() == UserAccount.Status.ACTIVE).count();
            if (activeAdmins <= 1) throw new ApiException(HttpStatus.CONFLICT, "LAST_ACTIVE_ADMIN", "마지막 활성 관리자 계정은 정지할 수 없습니다.");
        }
        if (user.getId() == actorId) throw new ApiException(HttpStatus.CONFLICT, "SELF_SUSPENSION", "자신의 관리자 계정은 정지할 수 없습니다.");
        if (reason.length() > 500) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REASON", "정지 사유는 500자 이하로 입력해 주세요.");
        user.suspend(reason);
    }

    private static ApiException conflict(String message) { return new ApiException(HttpStatus.CONFLICT, "STATE_CONFLICT", message); }
}
