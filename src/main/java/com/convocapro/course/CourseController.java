package com.convocapro.course;

import com.convocapro.activity.PracticeActivityRepository;
import com.convocapro.auth.AuthService;
import com.convocapro.user.AppUser;
import com.convocapro.user.Plan;
import com.convocapro.user.ProfileType;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/courses")
public class CourseController {
    private final CourseUnitRepository units;
    private final PracticeActivityRepository activities;
    private final AuthService auth;

    public CourseController(CourseUnitRepository units, PracticeActivityRepository activities, AuthService auth) {
        this.units = units;
        this.activities = activities;
        this.auth = auth;
    }

    @GetMapping
    public List<CourseDto> byProfile(@RequestParam ProfileType profile,
            @RequestHeader(name = "Authorization", required = false) String authorization) {
        AppUser user = auth.currentUser(authorization);
        ProfileType profileToLoad = profile == ProfileType.FULL ? ProfileType.TECNICO : profile;
        if (user.getPlan() == Plan.GRATIS || (user.getPlan() == Plan.PRO && user.getProfile() != profileToLoad)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }

        return units.findByProfileOrderBySortOrderAsc(profileToLoad).stream()
                .map(u -> new CourseDto(
                        u.getId(),
                        u.getTitle(),
                        u.getDescription(),
                        u.getVideoUrl(),
                        u.getPdfUrl(),
                        u.getExcelUrl(),
                        activities.findByUnitId(u.getId()).stream().map(CourseDto.ActivityDto::from).toList()
                ))
                .toList();
    }
}
