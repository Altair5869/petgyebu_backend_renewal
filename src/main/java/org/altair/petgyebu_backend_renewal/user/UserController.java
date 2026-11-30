package org.altair.petgyebu_backend_renewal.user;

import jakarta.validation.Valid;
import org.altair.petgyebu_backend_renewal.auth.AuthUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users/me")
public class UserController {

    record MeResponse(long id, String provider, String petType) {

        static MeResponse of(User user) {
            return new MeResponse(user.id(), user.provider(), user.petType());
        }
    }

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping
    MeResponse me(@AuthenticationPrincipal AuthUser authUser) {
        return MeResponse.of(userService.me(authUser.userId()));
    }

    @PutMapping("/pet")
    MeResponse selectPet(@AuthenticationPrincipal AuthUser authUser, @Valid @RequestBody PetRequest request) {
        return MeResponse.of(userService.selectPet(authUser.userId(), request));
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void withdraw(@AuthenticationPrincipal AuthUser authUser,
            @RequestBody(required = false) WithdrawRequest request) {
        userService.withdraw(authUser.userId(), request == null ? null : request.appleAuthorizationCode());
    }
}
