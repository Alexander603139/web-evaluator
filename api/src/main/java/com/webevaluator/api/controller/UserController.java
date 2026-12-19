package com.webevaluator.api.controller;

import com.webevaluator.core.domain.Role; // Импортируем Enum
import com.webevaluator.core.domain.User;
import com.webevaluator.auth.repository.UserRepository;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;


import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class UserController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @GetMapping
    public ResponseEntity<List<UserResponse>> getAllUsers() {
        List<UserResponse> users = userRepository.findAll().stream()
                // .name() превращает Enum в String
                .map(u -> new UserResponse(u.getId(), u.getUsername(), u.getRole().name(),
                        u.getCreatedAt(), u.getComment(), u.getAiEnabled()))
                .collect(Collectors.toList());
        return ResponseEntity.ok(users);
    }

    @PostMapping
    public ResponseEntity<UserResponse> createUser(@RequestBody CreateUserRequest request) {
        if (userRepository.findByUsername(request.getUsername()).isPresent()) {
            throw new IllegalArgumentException("Пользователь с таким именем уже существует");
        }

        User user = new User();
        user.setUsername(request.getUsername());
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));

        // Конвертируем строку в Enum Role
        Role roleEnum = "ADMIN".equalsIgnoreCase(request.getRole()) ? Role.ADMIN : Role.USER;
        user.setRole(roleEnum);

        user = userRepository.save(user);

        return ResponseEntity.ok(new UserResponse(user.getId(), user.getUsername(), user.getRole().name(),
                user.getCreatedAt(), user.getComment(), user.getAiEnabled()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteUser(@PathVariable UUID id) {
        userRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    // --- DTOs ---
    @Data
    public static class CreateUserRequest {
        private String username;
        private String password;
        private String role;
    }

    @PatchMapping("/{id}/comment")
    public ResponseEntity<Void> updateComment(@PathVariable UUID id, @RequestBody java.util.Map<String, String> body) {
        User user = userRepository.findById(id).orElseThrow(() -> new RuntimeException("User not found"));
        user.setComment(body.get("comment"));
        userRepository.save(user);
        return ResponseEntity.ok().build();
    }

    @PatchMapping("/{id}/ai-enabled")
    public ResponseEntity<Void> setAiEnabled(@PathVariable UUID id, @RequestBody java.util.Map<String, Boolean> body) {
        User user = userRepository.findById(id).orElseThrow(() -> new RuntimeException("User not found"));
        if (user.getRole() == Role.ADMIN) {
            return ResponseEntity.badRequest().build(); // для ADMIN всегда включено
        }
        user.setAiEnabled(Boolean.TRUE.equals(body.get("aiEnabled")));
        userRepository.save(user);
        return ResponseEntity.ok().build();
    }

    public record UserResponse(UUID id, String username, String role, OffsetDateTime createdAt, String comment, Boolean aiEnabled) {}
}