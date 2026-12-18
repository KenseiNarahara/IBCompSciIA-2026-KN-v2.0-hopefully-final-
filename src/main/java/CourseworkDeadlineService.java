import com.google.api.services.classroom.Classroom;
import com.google.api.services.classroom.model.Course;
import com.google.api.services.classroom.model.CourseWork;
import com.google.api.services.classroom.model.Date;
import com.google.api.services.classroom.model.ListCoursesResponse;
import com.google.api.services.classroom.model.ListCourseWorkResponse;
import com.google.api.services.classroom.model.TimeOfDay;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class CourseworkDeadlineService {
    private final Classroom classroom;
    private final Clock clock;
    private final ZoneId zoneId;

    public CourseworkDeadlineService(Classroom classroom, ZoneId zoneId) {
        this(classroom, zoneId, Clock.system(zoneId));
    }
    CourseworkDeadlineService(Classroom classroom, ZoneId zoneId, Clock clock) {
        this.classroom = classroom;
        this.zoneId = zoneId;
        this.clock = clock;
    }
    public List<Deadline> getDeadlinesForAllCourses() throws IOException {
        return getDeadlinesForCourses(getCourses());
    }
    public List<Course> getCourses() throws IOException {
        List<Course> courses = new ArrayList<>();
        String pageToken = null;
        do {
            ListCoursesResponse response = classroom.courses().list()
                    .setCourseStates(List.of("ACTIVE"))
                    .setPageSize(100)
                    .setPageToken(pageToken)
                    .execute();
            if (response.getCourses() != null) {
                courses.addAll(response.getCourses());
            }
            pageToken = response.getNextPageToken();
        } while (pageToken != null);
        return courses;
    }
    public List<Deadline> getDeadlinesForCourses(List<Course> courses) throws IOException {
        List<Deadline> deadlines = new ArrayList<>(); //makes a new array list of deadlines to store all the deadlines for all the courses
        for (Course course : courses) {
            addCourseDeadlines(course, deadlines);
        }
        deadlines.sort(Comparator.comparing(Deadline::getDueAt));
        return deadlines; //deadlines appear in ascending due-date order, comparator to obtain the dueAt value from each Deadline and compares with natural ordering. basically just sorting it (not a new list, don't worry)
    }
    public Duration getTimeUntilDue(CourseWork coursework) {
        LocalDateTime dueAt = toDueDateTime(coursework);
        LocalDateTime now = LocalDateTime.now(clock.withZone(zoneId));
        return Duration.between(now, dueAt);
    }
    private void addCourseDeadlines(Course course, List<Deadline> deadlines) throws IOException {
        String pageToken = null;
        do {
            System.out.printf(
                    "Fetching coursework for course '%s' (ID: %s)%n",
                    course.getName(),
                    course.getId());
            ListCourseWorkResponse response = classroom.courses()
                    .courseWork()
                    .list(course.getId())
                    .setPageSize(100)
                    .setPageToken(pageToken)
                    .execute();
            List<CourseWork> courseworkList = response.getCourseWork();
            if (courseworkList != null) {
                for (CourseWork coursework : courseworkList) {
                    if (coursework.getDueDate() != null) {
                        LocalDateTime dueAt = toDueDateTime(coursework);
                        Duration timeUntilDue = Duration.between(
                                LocalDateTime.now(clock.withZone(zoneId)), dueAt);
                        deadlines.add(new Deadline(course.getId(), course.getName(), coursework, dueAt, timeUntilDue));
                    }
                }
            }
            pageToken = response.getNextPageToken();
        } while (pageToken != null);
    }
    private LocalDateTime toDueDateTime(CourseWork coursework) {
        Date dueDate = coursework.getDueDate();
        if (dueDate == null) {
            throw new IllegalArgumentException("Coursework has no due date");
        }

        LocalDate date = LocalDate.of(dueDate.getYear(), dueDate.getMonth(), dueDate.getDay());
        TimeOfDay dueTime = coursework.getDueTime(); //end of day fallback so local time for due date is 23:59 if there is nothing set (usually that way on gc)
        LocalTime time = dueTime == null 
                ? LocalTime.of(23, 59)
                : LocalTime.of(
                        valueOrDefault(dueTime.getHours(), 0),
                        valueOrDefault(dueTime.getMinutes(), 0),
                        valueOrDefault(dueTime.getSeconds(), 0),
                        valueOrDefault(dueTime.getNanos(), 0));
        return LocalDateTime.of(date, time);
    }
    private int valueOrDefault(Integer value, int defaultValue) {
        return value == null ? defaultValue : value; //used in code to get value of time, if it is null then return to default value, otherwise return the value itself. In code above, default value is set as 0 for the time components, so it will return 0 if any of them are null
    }

    public final class Deadline {
        private final String courseId;
        private final String courseName;
        private final CourseWork coursework;
        private final LocalDateTime dueAt;
        private final Duration timeUntilDue;

        private Deadline(
            String courseId,
                String courseName,
                CourseWork coursework,
                LocalDateTime dueAt,
                Duration timeUntilDue) {
            this.courseId = courseId;
            this.courseName = courseName;
            this.coursework = coursework;
            this.dueAt = dueAt;
            this.timeUntilDue = timeUntilDue;
        }
        public String getCourseName() {
            return courseName;
        }
        public String getCourseId() {
            return courseId;
        }
        public CourseWork getCoursework() {
            return coursework;
        }
        public LocalDateTime getDueAt() {
            return dueAt;
        }
        public Duration getTimeUntilDue() {
            return timeUntilDue;
        }
    }
}
