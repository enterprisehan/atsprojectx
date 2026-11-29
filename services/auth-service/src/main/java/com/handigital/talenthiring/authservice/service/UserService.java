package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.dto.*;
import com.handigital.talenthiring.authservice.entity.User;
import com.handigital.talenthiring.authservice.exception.BadRequestException;
import com.handigital.talenthiring.authservice.exception.NotFoundException;
import com.handigital.talenthiring.authservice.exception.PermissionDeniedException;
import com.handigital.talenthiring.authservice.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * User-management business logic — direct port of Python's
 * {@code app/services/user_service.py}: staff CRUD, recruiter/hiring-manager
 * pickers, disable/deactivate toggles, and avatar upload/fetch/delete. Every
 * operation is scoped to the caller's own tenant (ticket §14).
 */
@Service
public class UserService {

    /** Bounded avatar size (Python's LOW-24 fix: bounded base64 decode). */
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    /** Upper bound for one {@code GET /users/names} lookup. */
    static final int MAX_NAME_LOOKUP_IDS = 500;

    private final UserRepository userRepository;
    private final PermissionService permissionService;

    public UserService(UserRepository userRepository, PermissionService permissionService) {
        this.userRepository = userRepository;
        this.permissionService = permissionService;
    }

    /**
     * Display names for the requested ids within the caller's tenant, in the
     * order requested (duplicates collapsed). Ids that do not exist or belong
     * to another tenant are omitted rather than reported, so the response never
     * confirms another tenant's ids. The display name is {@code name}, falling
     * back to {@code username} when no name was ever set.
     */
    @Transactional(readOnly = true)
    public List<UserNameResponse> getUserNames(String tenantId, List<Integer> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new BadRequestException("ids is required");
        }
        List<Integer> requested = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (requested.isEmpty()) {
            throw new BadRequestException("ids is required");
        }
        if (requested.size() > MAX_NAME_LOOKUP_IDS) {
            throw new BadRequestException("At most " + MAX_NAME_LOOKUP_IDS + " ids may be requested at once");
        }
        Map<Integer, User> found = new HashMap<>();
        for (User user : userRepository.findByTenantIdAndIdIn(tenantId, requested)) {
            found.put(user.getId(), user);
        }
        return requested.stream()
                .filter(found::containsKey)
                .map(id -> {
                    User user = found.get(id);
                    String name = user.getName() != null && !user.getName().isBlank()
                            ? user.getName() : user.getUsername();
                    return new UserNameResponse(id, name);
                })
                .toList();
    }

    public RecruitersListResponse getRecruitersAndManagement(String tenantId) {
        List<String> recruiters = userRepository.findByTenantIdAndUserTypeOrderById(tenantId, "RECRUITER")
                .stream().map(User::getUsername).toList();
        List<String> management = userRepository.findByTenantIdAndUserTypeOrderById(tenantId, "MANAGEMENT")
                .stream().map(User::getUsername).toList();
        return new RecruitersListResponse(recruiters, management);
    }

    public UserOptionsResponse getRecruiterOptions(String tenantId, String department) {
        return options(tenantId, "RECRUITER", department);
    }

    public UserOptionsResponse getHiringManagerOptions(String tenantId, String department) {
        return options(tenantId, "HIRING_MANAGER", department);
    }

    public UserOptionsResponse getAttendeeOptions(String tenantId, String department) {
        List<User> users = userRepository.findByTenantIdAndUserTypeNotOrderById(tenantId, "CANDIDATE");
        boolean matched = true;
        if (department != null && !department.isBlank()) {
            String wanted = normalizeDepartment(department);
            List<User> filtered = users.stream()
                    .filter(u -> normalizeDepartment(u.getDepartment()).equals(wanted))
                    .toList();
            if (!filtered.isEmpty()) {
                users = filtered;
            } else {
                matched = false;
            }
        }
        List<UserOptionResponse> options = users.stream()
                .map(u -> new UserOptionResponse(u.getId(), u.getName(), u.getUsername(), u.getEmail(), u.getActive(), u.getDepartment()))
                .toList();
        return new UserOptionsResponse(options, matched);
    }

    private UserOptionsResponse options(String tenantId, String userType, String department) {
        List<User> users = userRepository.findByTenantIdAndUserTypeOrderById(tenantId, userType);
        boolean matched = true;
        if (department != null && !department.isBlank()) {
            String wanted = normalizeDepartment(department);
            List<User> filtered = users.stream()
                    .filter(u -> normalizeDepartment(u.getDepartment()).equals(wanted))
                    .toList();
            if (!filtered.isEmpty()) {
                users = filtered;
            } else {
                matched = false;
            }
        }
        List<UserOptionResponse> options = users.stream()
                .map(u -> new UserOptionResponse(u.getId(), u.getName(), u.getUsername(), u.getEmail(), u.getActive(), u.getDepartment()))
                .toList();
        return new UserOptionsResponse(options, matched);
    }

    private String normalizeDepartment(String value) {
        return (value == null ? "" : value).strip().toLowerCase();
    }

    @Transactional
    public UserResponse updateStaff(String tenantId, Integer userId, String department) {
        User user = userRepository.findByIdAndTenantId(userId, tenantId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        if (department != null) {
            String trimmed = department.strip();
            user.setDepartment(trimmed.isEmpty() ? null : trimmed);
        }
        userRepository.save(user);
        return UserResponse.from(user);
    }

    private StaffResponse staffRow(String tenantId, User u) {
        return new StaffResponse(u.getId(), u.getUsername(), u.getName(), u.getEmail(), u.getUserType(),
                permissionService.roleLabel(tenantId, u.getUserType()), u.getActive(), u.getVerified(), u.getDepartment());
    }

    public List<StaffResponse> listStaff(String tenantId) {
        // Bounded at 1000 rows for the un-paginated path, matching Python.
        return userRepository.findByTenantIdAndUserTypeNotOrderById(tenantId, "CANDIDATE", PageRequest.of(0, 1000))
                .stream().map(u -> staffRow(tenantId, u)).toList();
    }

    public PagedResponse<StaffResponse> listStaffPage(String tenantId, int page, int size) {
        Page<User> result = userRepository.findByTenantIdAndUserTypeNotOrderById(tenantId, "CANDIDATE", PageRequest.of(page - 1, size));
        List<StaffResponse> items = result.getContent().stream().map(u -> staffRow(tenantId, u)).toList();
        int pages = Math.max(1, (int) Math.ceil((double) result.getTotalElements() / size));
        return new PagedResponse<>(items, result.getTotalElements(), page, size, pages);
    }

    /**
     * Toggles {@code is_verified}. Management-only.
     *
     * Python's {@code disable_user} additionally mirrors the change onto a
     * second row of type "management" sharing the same username. That branch
     * is preserved-but-dead in both implementations: {@code username} carries a
     * {@code UNIQUE} constraint (V1 migration here; the equivalent constraint in
     * Python's own {@code User} model), so no two rows can ever share a
     * username — there is nothing to mirror onto. Documented rather than
     * silently dropped, since the ticket asks for intentional differences to be
     * called out, not for provably-unreachable legacy code to be quietly cut.
     */
    @Transactional
    public String disableUser(User actor, String userName, boolean status) {
        requireManagement(actor);
        User user = userRepository.findByUsernameAndTenantId(userName, actor.getTenantId())
                .orElseThrow(() -> new NotFoundException("User not found"));

        user.setVerified(status);
        userRepository.save(user);

        String kind = "MANAGEMENT".equals(user.getUserType()) ? "management" : "recruiter";
        return status
                ? "Verification status updated for " + kind + " account"
                : "Verification status updated to unverified for " + kind + " account";
    }

    /** Legacy quirk preserved verbatim from Python: does NOT persist any status
     * change, it only returns the refreshed management/recruiter lists. */
    public ActiveUsersResponse listActiveUsers(String tenantId, String username) {
        userRepository.findByUsernameAndTenantId(username, tenantId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        List<UserResponse> management = userRepository.findByTenantIdAndUserTypeOrderById(tenantId, "MANAGEMENT")
                .stream().map(UserResponse::from).toList();
        List<UserResponse> recruiters = userRepository.findByTenantIdAndUserTypeOrderById(tenantId, "RECRUITER")
                .stream().map(UserResponse::from).toList();
        return new ActiveUsersResponse("User status updated successfully", username, management, recruiters);
    }

    @Transactional
    public DeactivateUserResponse deactivateUser(User actor, String userName, boolean status) {
        requireManagement(actor);
        User target = userRepository.findByUsernameAndTenantId(userName, actor.getTenantId())
                .orElseThrow(() -> new NotFoundException("User not found."));
        if (!"MANAGEMENT".equals(target.getUserType()) && !"RECRUITER".equals(target.getUserType())) {
            throw new BadRequestException("User is neither a management nor a recruiter account.");
        }

        target.setActive(status);
        userRepository.save(target);

        String action = status ? "activated" : "deactivated";
        String capitalizedType = target.getUserType().substring(0, 1).toUpperCase() + target.getUserType().substring(1);
        String message = capitalizedType + " account " + userName + " has been successfully " + action + ".";

        List<UserActiveStatus> users = userRepository.findByTenantIdOrderById(actor.getTenantId())
                .stream().map(u -> new UserActiveStatus(u.getId(), u.getUsername(), u.getActive())).toList();
        return new DeactivateUserResponse(List.of(message), users);
    }

    private void requireManagement(User actor) {
        if (!"MANAGEMENT".equals(actor.getUserType()) && !permissionService.isAdmin(actor.getTenantId(), actor.getUserType())) {
            throw new PermissionDeniedException("Unauthorized access");
        }
    }

    // ---------------------------------------------------------------- images

    @Transactional
    public String uploadImage(String tenantId, Integer userId, String imageBase64, String filename,
                               boolean imageDeleteStatus) {
        User user = userRepository.findByIdAndTenantId(userId, tenantId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        user.setFilename(filename);
        user.setImageFile(decodeBounded(imageBase64));
        user.setImageDeleted(imageDeleteStatus);
        userRepository.save(user);
        return "Image updated successfully";
    }

    public ImageData getImage(String tenantId, Integer userId) {
        User user = userRepository.findByIdAndTenantId(userId, tenantId).orElse(null);
        if (user == null || user.getImageFile() == null) {
            throw new NotFoundException("Image not found");
        }
        byte[] data = user.getImageFile();
        String mimeType = detectImageMimeType(data);
        if (mimeType == null) {
            // Stored bytes aren't a recognised image format — an internal data
            // problem, not a caller error. Falls through to the catch-all 500
            // handler, matching Python's own 500 for this case.
            throw new IllegalStateException("Unsupported image format for user " + userId);
        }
        return new ImageData(data, mimeType);
    }

    @Transactional
    public String deleteImage(String tenantId, Integer userId, boolean imageDeleteStatus) {
        User user = userRepository.findByIdAndTenantId(userId, tenantId)
                .orElseThrow(() -> new NotFoundException("User not found"));
        user.setImageFile(null);
        user.setFilename(null);
        user.setImageDeleted(imageDeleteStatus);
        userRepository.save(user);
        return "Image file deleted successfully";
    }

    private byte[] decodeBounded(String base64) {
        // A data: URL prefix, if present, is stripped before decoding.
        String cleaned = base64.contains(",") ? base64.substring(base64.indexOf(',') + 1) : base64;
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(cleaned);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid image data");
        }
        if (decoded.length > MAX_IMAGE_BYTES) {
            throw new BadRequestException("Image exceeds the maximum allowed size");
        }
        return decoded;
    }

    private String detectImageMimeType(byte[] data) {
        if (data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (data.length >= 8 && (data[0] & 0xFF) == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47) {
            return "image/png";
        }
        return null;
    }

    public record ImageData(byte[] bytes, String mimeType) {
    }
}
