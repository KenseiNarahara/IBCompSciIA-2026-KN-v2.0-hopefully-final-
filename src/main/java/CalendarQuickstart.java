import com.google.api.client.auth.oauth2.Credential;
import com.google.api.client.extensions.java6.auth.oauth2.AuthorizationCodeInstalledApp;
import com.google.api.client.extensions.jetty.auth.oauth2.LocalServerReceiver;
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeFlow;
import com.google.api.client.googleapis.auth.oauth2.GoogleClientSecrets;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.JsonFactory;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.util.DateTime;
import com.google.api.client.util.store.FileDataStoreFactory;
import com.google.api.services.calendar.Calendar;
import com.google.api.services.calendar.CalendarScopes;
import com.google.api.services.calendar.model.Event;
import com.google.api.services.calendar.model.EventDateTime;
import com.google.api.services.calendar.model.Events;
import com.google.api.services.classroom.Classroom;
import com.google.api.services.classroom.ClassroomScopes;
import com.google.api.services.classroom.model.Course;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;

/**
 //reads gc coursework, ranks it, and schedules study sessions on user's primary Google Calendar
 */
public class CalendarQuickstart {
  private static final String APPLICATION_NAME = "Classroom Coursework Study Planner";
  private static final JsonFactory JSON_FACTORY = GsonFactory.getDefaultInstance(); //for google API JSON parsing
  private static final String TOKENS_DIRECTORY_PATH = "tokens";
  private static final String CREDENTIALS_FILE_PATH = "/credentials.json"; //credentials apparently doesn't need both for Calendar and GC, can add just one for both
  private static final int DAILY_START_HOUR = 8; //make sure working hours are reasonable, only from 8am to 10pm
  private static final int DAILY_END_HOUR = 22;
  private static final int MINIMUM_SESSION_MINUTES = 30; //minimum time for study is 30 minutes, maximum time is 4 hours
  private static final int MAXIMUM_SESSION_MINUTES = 240;
  private static final List<String> SCOPES = Arrays.asList( //scopes for both calendar and classroom, can read coursework and courses (from the student perspective), and can read and create calendar events
      ClassroomScopes.CLASSROOM_COURSES_READONLY,
      ClassroomScopes.CLASSROOM_COURSEWORK_ME_READONLY,
      CalendarScopes.CALENDAR_EVENTS);

  private CalendarQuickstart() {} //private constructor to prevent other classes from creating other instances of this class, don't need to create new object

  public static void main(String... args) throws IOException, GeneralSecurityException {
    ZoneId zone = ZoneId.systemDefault(); //initialize zone, user might be in different time zones so it will account for that
    Scanner input = new Scanner(System.in); //scanner that we learned in class for manual input
    NetHttpTransport transport = new NetHttpTransport();
    Credential credential = getCredentials(transport); //calls getcredentials, stored for authentication
    Classroom classroom = new Classroom.Builder(transport, JSON_FACTORY, credential)
        .setApplicationName(APPLICATION_NAME)
        .build();
    //creates new google classroom API client (from google api docs that I found online), uses the redentials, transport, and json factory
    CourseworkDeadlineService deadlineService = new CourseworkDeadlineService(classroom, zone); //calls on the coursework deadline service class to get deadlines for all courses, feeds in classroom API client and the timezone
    List<Course> courses = deadlineService.getCourses(); //gets all courses enrolled in (this command is from the other class as well)
    if (courses.isEmpty()) {
      System.out.println("No active Classroom courses were found.");
      return; //to ensure no error if user is not enrolled in any courses.
    }

    Map<String, Double> quarterPointsByCourse = new HashMap<>(); //difficult part, hashmap to associate each course with estimated total available points for the quarter. the string is for course ID< and double is the estimated totall points in a quarter that the user will enter
    System.out.println("Please enter the estimated total available points for this quarter for this course.");
    for (Course course : courses) {
      quarterPointsByCourse.put(course.getId(), turnintoPositiveNumber( //hash map so that you can map out two variables together. turnintoPositiveNumber is used here to ensure a positive number is entered, and then put command is used to store all of these values in the hash map, with the course ID as the key and the estimated total points as the value
          input, course.getName() + " (quarter points): "));
    }

    List<CourseworkDeadlineService.Deadline> deadlines = //getdeadlinesforallcourses is a method called upon from the other supporting class, creates an array list 
        deadlineService.getDeadlinesForCourses(courses);
    List<Assignment> assignments = new ArrayList<>();
    for (CourseworkDeadlineService.Deadline deadline : deadlines) {
      Double maxPoints = deadline.getCoursework().getMaxPoints() == null //.getcoursework and .getmaxpoints is called upon from supporting class again
          ? null : deadline.getCoursework().getMaxPoints().doubleValue();
      if (maxPoints == null || maxPoints <= 0) { //if the max points is null or less than or equal to 0, then it will prompt the user to enter the max points for that assignment instead
        maxPoints = turnintoPositiveNumber(input, "Points for '"
            + deadline.getCoursework().getTitle() + "' in " + deadline.getCourseName() + ": ");
      }
      double gradePercentage = 100.0 * maxPoints / quarterPointsByCourse.get(deadline.getCourseId()); //this part is pretty much the same as urgency score calculator, calculates the grade percentage by dividing the max points by the total points for that course and multiplying by 100 to get a percentage, 
      double daysUntilDue = Duration.between(LocalDateTime.now(zone), deadline.getDueAt()).toMillis() //feeds input for urgency score calculator
          / 86_400_000.0;
      double score = UrgencyScoreCalculator.calculateUrgencyScore(
          deadline.getDueAt(), LocalDateTime.now(zone), daysUntilDue, gradePercentage); 
      int workMinutes = estimateWorkMinutes(gradePercentage); //then create workminutes for inputting into google calendar based on the grade percentage
      assignments.add(new Assignment(deadline, maxPoints, gradePercentage, score, workMinutes));
    }

    assignments.sort(Comparator.comparingDouble(Assignment::getUrgencyScore).reversed() //comparator compares the urgency score of each of the assginments, and then sorts in descending order.
        .thenComparing(assignment -> assignment.deadline.getDueAt())); //if two assignments have same urgency score, then it will compare the due date and sort based on that in descending order
    if (assignments.isEmpty()) { //.reversed so that assignments can be sorted in descending order
      System.out.println("No coursework with due dates was found.");
      return; //if no assignments, just return and don't do anything else
    }

    printRanking(assignments, zone); //prints out the ranking of the assignments based on urgency score (and due date if same urgency score)
    if (!confirm(input, "Create study events on your primary Google Calendar? [Choose y/N]: ")) {
      System.out.println("No calendar events were created."); //these are both methods (confirm and print ranking) below
      return;
    }

    List<Assignment> futureAssignments = new ArrayList<>(); //make an arraylist of future assignments, and then filter out the assignments that are already overdue (due date is before current date, comapring current date and due date)
    LocalDateTime now = LocalDateTime.now(zone);
    for (Assignment assignment : assignments) {
      if (assignment.deadline.getDueAt().isAfter(now)) {
        futureAssignments.add(assignment); //add as future assignment if the due date is after the current date, otherwise it will not be added to the future assignments list
      }
    }
    if (futureAssignments.isEmpty()) {
      System.out.println("All listed assignments are overdue; no study events can be scheduled, please complete the overdue assignments first."); //if all assignments are overdue, then no study events will be scheduled.
      return; //if all assignments are overdue, then no study events will be scheduled.
    }

    Calendar calendar = new Calendar.Builder(transport, JSON_FACTORY, credential)
        .setApplicationName(APPLICATION_NAME) //calendar builder to create a new calender object, found this online in the google calendar api docs
        .build();
    int created = scheduleAssignments(calendar, futureAssignments, zone, now);
    System.out.printf("Created %d study event(s).%n", created);
  }
    //below are all of the method used in the main method above, all static methods so that they can be called without creating an instance 
  private static Credential getCredentials(NetHttpTransport transport) throws IOException {
    InputStream input = CalendarQuickstart.class.getResourceAsStream(CREDENTIALS_FILE_PATH);
    if (input == null) {
      throw new FileNotFoundException("Resource not found: " + CREDENTIALS_FILE_PATH); //get credentials method is used to get credentials from the API, I had to do this instead of having two main classes
    } //this is to combine the two quickstart classes from classroom and calendar into one (that I found online), so that use doesn't have to run two separate classes
    GoogleClientSecrets secrets = GoogleClientSecrets.load(JSON_FACTORY, new InputStreamReader(input));
    GoogleAuthorizationCodeFlow flow = new GoogleAuthorizationCodeFlow.Builder(
        transport, JSON_FACTORY, secrets, SCOPES)
        .setDataStoreFactory(new FileDataStoreFactory(new File(TOKENS_DIRECTORY_PATH)))
        .setAccessType("offline")
        .build();
    LocalServerReceiver receiver = new LocalServerReceiver.Builder().setPort(8888).build();
    return new AuthorizationCodeInstalledApp(flow, receiver).authorize("user");
  }

  private static double turnintoPositiveNumber(Scanner input, String prompt) {
    while (true) { //just to make sure that the inputs are positive for the max available points
      System.out.print(prompt);
      String value = input.nextLine().trim();
      try {
        double parsed = Double.parseDouble(value);
        if (Double.isFinite(parsed) && parsed > 0) {
          return parsed;
        }
      } catch (NumberFormatException ignored) {
        // Ask again with a clearer constraint.
      }
      System.out.println("Enter a positive number.");
    }
  }

  private static boolean confirm(Scanner input, String prompt) { //to confirm if they want to create study sessions for the chosen assignment. 
    System.out.print(prompt);
    String answer = input.nextLine().trim();
    return answer.equalsIgnoreCase("y") || answer.equalsIgnoreCase("yes"); //if yes or yes, then return true. don't need if else because it'll just return false if it's not true
  }

  private static int estimateWorkMinutes(double gradePercentage) { //to estimate the work minutes for each assignment based on grade percentage
    long estimate = Math.round(gradePercentage * 10.0);
    return (int) Math.max(MINIMUM_SESSION_MINUTES,
        Math.min(MAXIMUM_SESSION_MINUTES, estimate));
  }

  private static void printRanking(List<Assignment> assignments, ZoneId zone) { //prints out ranking of the assignments based on urgency score (and due date if same urgency score)
    System.out.println("\nAssignment urgency ranking (highest first):");
    for (int index = 0; index < assignments.size(); index++) {
      Assignment assignment = assignments.get(index);
      System.out.printf("%d. [%s] %s — urgency %.1f, %.2f/quarter points (%.1f%%), "
              + "%d min, due %s%n", //%d is integer, %s is string, urgency %.1f is rounded to one decimal place, %2f is rounded to two decimal places, %.1f%% print literal "%" symbol. %n is new line
          index + 1, assignment.deadline.getCourseName(), assignment.deadline.getCoursework().getTitle(), assignment.urgencyScore, assignment.points, assignment.gradePercentage, assignment.workMinutes, assignment.deadline.getDueAt().atZone(zone));
    }
  }

  private static int scheduleAssignments(Calendar calendar, List<Assignment> assignments, ZoneId zone, LocalDateTime now) throws IOException {
    LocalDateTime latestDue = assignments.stream() //scheduling based on calendar, list of assignments, zone, current time
        .map(assignment -> assignment.deadline.getDueAt())
        .max(LocalDateTime::compareTo)
        .orElse(now);
    ZonedDateTime rangeStart = now.atZone(zone); //range for scheduling is from current time to latest due date, so that it can schedule all assignments before the latest due date
    ZonedDateTime rangeEnd = latestDue.atZone(zone);
    List<TimeRange> busyRanges = new ArrayList<>(); //busyranges is an arraylist of time ranges that are already busy or filled, so that the work sessions can be scheduled in free time slots instead
    String pageToken = null;
    do { //gets all the events from the primary calendar of the user, and then adds them to the busy range
      Events response = calendar.events().list("primary")
          .setTimeMin(new DateTime(rangeStart.toInstant().toEpochMilli())) //range starts from the current time to the latest assignment due date, so that it can schedule all assignments before the latest due date
          .setTimeMax(new DateTime(rangeEnd.toInstant().toEpochMilli()))
          .setSingleEvents(true)
          .setOrderBy("startTime")
          .setMaxResults(2500) //up to 2500 events can be retrieved for one page
          .setPageToken(pageToken)
          .execute(); //sends request to the google calendar API to get all the events from the primary calendar of the user, and then adds them to the busy range
      if (response.getItems() != null) {
        for (Event event : response.getItems()) {
          TimeRange busy = toRange(event, zone); //toRange method is used to convert event to a time range
          if (busy != null) {
            busyRanges.add(busy); //adds it
          }
        }
      }
      pageToken = response.getNextPageToken();
    } while (pageToken != null);
    busyRanges.sort(Comparator.comparing(range -> range.start)); //until getNextPageToken is null (no more pages returned from Google), then sorts the busy ranges by start time, from earliest to latest so that finding free time slots is easier

    Set<Assignment> scheduled = new HashSet<>(); //creates a new hashset for the all coursework assigned to the user
    int created = 0; //created assignments counter, to count how many assignments have been scheduled
    LocalDate firstDay = now.toLocalDate(); //first day available is the current date, last day available is latest due date
    LocalDate lastDay = latestDue.toLocalDate();
    for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) { //makes sure that the scheduling is done for each day from the first day to the last day, and then increments the day by one each time
      List<TimeRange> gaps = findFreeGaps(day, now, busyRanges, zone);
      for (TimeRange gap : gaps) {
        int capacityMinutes = (int) Duration.between(gap.start, gap.end).toMinutes(); //capacity minutes is the total time available in the free gap, and then it will check if the capacity minutes is less than the minimum session minutes (30 minutes), then it will skip that gap and move on to the next gap
        if (capacityMinutes < MINIMUM_SESSION_MINUTES) {
          continue;
        }
        List<Assignment> eligible = new ArrayList<>(); //add assignments into eligible list if they are not already scheduled, and if the due date is after the end of the gap (so that it can be scheduled before the due date), and if the work minutes is less than or equal to the capacity minutes (so that it can fit in the gap)
        for (Assignment assignment : assignments) {
          if (!scheduled.contains(assignment)
              && assignment.deadline.getDueAt().isAfter(
                  gap.start.toLocalDateTime().plusMinutes(assignment.workMinutes))
              && assignment.workMinutes <= capacityMinutes) {
            eligible.add(assignment);
          }
        }
        List<Assignment> selected = chooseWithKnapsack(eligible, capacityMinutes, gap.start); //0/1 knapsack problem, choose the assignments that will maximize the urgency score within the capacity minutes of the gap, and then schedule 
        selected.sort(Comparator.comparingDouble(Assignment::getUrgencyScore).reversed() //reversed so descending order of urgency score
            .thenComparing(assignment -> assignment.deadline.getDueAt()));
        ZonedDateTime start = gap.start; //start time for scheduling is the start of the gap found, and then it will schedule the assignments in the selected list, and then add the scheduled assignments to the scheduled hashset, and then increment the created counter by one for each assignment scheduled
        for (Assignment assignment : selected) {
          ZonedDateTime end = start.plusMinutes(assignment.workMinutes); //the end time for the session will be the start time plus the workminutes predicted needed for the assignment
          Event event = new Event() //create a new event for the assignment (this is something I found on google for using the calendar API), set summary, description, gradepercentage, points, deadline
              .setSummary("Study: " + assignment.deadline.getCoursework().getTitle())
              .setDescription(String.format(
                  "Course: %s\nUrgency score: %.1f\nGrade weight: %.1f%% "
                      + "(%.2f of estimated %.2f quarter points)\nDue: %s",
                  assignment.deadline.getCourseName(),
                  assignment.urgencyScore,
                  assignment.gradePercentage,
                  assignment.points,
                  // course point total is reflected in the percentage shown above.
                  assignment.points / (assignment.gradePercentage / 100.0),
                  assignment.deadline.getDueAt().atZone(zone))) //deadline based on the time zone of the user
              .setStart(new EventDateTime()
                  .setDateTime(new DateTime(start.toInstant().toEpochMilli()))
                  .setTimeZone(zone.getId()))
              .setEnd(new EventDateTime()
                  .setDateTime(new DateTime(end.toInstant().toEpochMilli()))
                  .setTimeZone(zone.getId()));
          calendar.events().insert("primary", event).execute(); //executes the inserting of the created caleendar event, updates scheduling state
          scheduled.add(assignment);
          created++; //increments the number of scheduled events by 1
          start = end; //the new start on which next events can be scheduled will become the end of this study session
          System.out.printf("Scheduled %s — %s at %s%n",
              assignment.deadline.getCourseName(),
              assignment.deadline.getCoursework().getTitle(),
              event.getStart().getDateTime()); //the "" gives the format, the following will be plugged into the % variables
        }
      }
    }

    for (Assignment assignment : assignments) { // loops for all the assignments in the assignment list
      if (!scheduled.contains(assignment)) { // if any of the assignments are not in the scheduled list, denoted by !, then a message will be returned saying that no fitting slot was available as a study session (Knapsack)
        System.out.printf("Not scheduled (no fitting free slot before due date): %s — %s%n",
            assignment.deadline.getCourseName(), assignment.deadline.getCoursework().getTitle());
      } 
    }
    return created;
  }

  private static TimeRange toRange(Event event, ZoneId zone) {
    if (event.getStart() == null || event.getEnd() == null) {
      return null; //if no start or end date for the event is given, then there will be no time range
    }
    ZonedDateTime start = toZonedDateTime(event.getStart(), zone); //converting the date of any event to accurate time based on the user's time zone
    ZonedDateTime end = toZonedDateTime(event.getEnd(), zone);
    return start == null || end == null || !end.isAfter(start) ? null : new TimeRange(start, end); //returns null if either: start is missing, end is missing, or if the end is not after start (impossible or invalid time range)
  }

  private static ZonedDateTime toZonedDateTime(EventDateTime value, ZoneId zone) { //this is the method used above, where the value of the eventdatetime is turned into the correct zone time based on zoneid for the user
    if (value.getDateTime() != null) {
      return Instant.ofEpochMilli(value.getDateTime().getValue()).atZone(zone); //if the value of datetime is not null, then the instant with time value into the milliseconds will be found
    }
    if (value.getDate() != null) {
      LocalDate date = LocalDate.parse(value.getDate().toString()); //parse the local date value, convert it to start of the day in the user's timezone (set timezone)
      return date.atStartOfDay(zone);
    }
    return null;
  }

  private static List<TimeRange> findFreeGaps( //finding free gaps within the primary google calendar schedule of the user
      LocalDate day, LocalDateTime now, List<TimeRange> busyRanges, ZoneId zone) {
    ZonedDateTime gapStart = day.atTime(DAILY_START_HOUR, 0).atZone(zone); //permit where the program is allowed to schedule the sessions
    ZonedDateTime gapEnd = day.atTime(DAILY_END_HOUR, 0).atZone(zone); //
    if (day.equals(now.toLocalDate()) && now.atZone(zone).isAfter(gapStart)) { //this is so that scheduling in the past is prevented
      gapStart = now.atZone(zone);
    }
    List<TimeRange> gaps = new ArrayList<>(); 
    ZonedDateTime cursor = gapStart; //initialize the new timerange list called gaps, cursor tracks point in time
    for (TimeRange busy : busyRanges) {
      if (!busy.end.isAfter(cursor) || !busy.start.isBefore(gapEnd)) {
        continue; //as long as: time range for event ends at or before the cursor, or if time range for event starts at or after the cursor 
      }
      ZonedDateTime busyStart = busy.start.isBefore(gapStart) ? gapStart : busy.start; // ?: is if-else, if the starting of busy period is before the start of the gap, then gapstart automatically replaces busystart and if not busy.start is busystart
      ZonedDateTime busyEnd = busy.end.isAfter(gapEnd) ? gapEnd : busy.end; //same but opposite usage
      if (busyStart.isAfter(cursor)) {
        gaps.add(new TimeRange(cursor, busyStart)); //if a scheduled event is after the current time, then a new timerange between the current time and start of that busy time will be created and allocated as free time
      }
      if (busyEnd.isAfter(cursor)) { //if period extends beyonf the current cursor, then the cursor is updated and moved forward
        cursor = busyEnd;
      }
      if (!cursor.isBefore(gapEnd)) { //if current time is not before the end of the day (10 pm), then break will stop the loop
        break;
      }
    }
    if (cursor.isBefore(gapEnd)) {
      gaps.add(new TimeRange(cursor, gapEnd)); //if the current time is before the end of the day (10pm), then a new timerange between current time and the end of the day will be allocated
    }
    return gaps;
  }

  // select max value subset where each assignment is used at most once
  private static List<Assignment> chooseWithKnapsack(List<Assignment> candidates, int capacity, ZonedDateTime slotStart) {
    if (candidates.isEmpty() || capacity <= 0) {
      return Collections.emptyList();
    }
    //if candidate of coursework is not received (or is empty) or the capacity left is less than 0, then return an empty list as there is nothing to schedule
    double[][] best = new double[candidates.size() + 1][capacity + 1]; //two dimensional array with total urgency score achievable for different assignment combinations and available time. Rows will be number of assignments plus one, columns available minutes plus one
    boolean[][] take = new boolean[candidates.size() + 1][capacity + 1];
    //Each cell in the array will actually represetn a particular optimization state, row indicates how many assignments were already considered
    //column shows amount of time used for the assignments
    //simply put, just tells you best possible urgency score (maximum), but not which combination of assignments produces the best results
    //the take line allows this last part to happen
    for (double[] row : best) {
      Arrays.fill(row, Double.NEGATIVE_INFINITY); //fill in every row of best with negative infinity so that the algorithm will distinguish between combinations possible and impossible, negative infinity represents impossible
    }
    best[0][0] = 0.0; //initialize
    for (int item = 1; item <= candidates.size(); item++) { //look at each assignment, start item at 1 
      Assignment assignment = candidates.get(item - 1); //retrieve current assignment (why -1? becaue first assignment is at index 0 becuase java does o based indexing)
      for (int used = 0; used <= capacity; used++) { //used assignments go up, while used is less than the capacity (available minutes),
        best[item][used] = best[item - 1][used]; //assignment is not selected, for eveyr possible duration find best, change to next item by doing -1
        if (assignment.workMinutes <= used) { //checks whether the assignment could fit, used minutes bigger than workminutes for the assignment
          int previousUsed = used - assignment.workMinutes; //calculate when assignment finishes
          LocalDateTime completion = slotStart.toLocalDateTime().plusMinutes(used);
          if (best[item - 1][previousUsed] != Double.NEGATIVE_INFINITY
              && !completion.isAfter(assignment.deadline.getDueAt())) {
            double withItem = best[item - 1][previousUsed] + assignment.urgencyScore;
            if (withItem > best[item][used]) {
              best[item][used] = withItem;
              take[item][used] = true;
            }
          }
        }
      }
    }
    int used = 0;
    for (int minutes = 1; minutes <= capacity; minutes++) {
      if (best[candidates.size()][minutes] > best[candidates.size()][used]) {
        used = minutes;
      }
    }
    List<Assignment> selected = new ArrayList<>();
    for (int item = candidates.size(); item > 0; item--) {
      if (take[item][used]) {
        Assignment assignment = candidates.get(item - 1);
        selected.add(assignment);
        used -= assignment.workMinutes;
      }
    }
    return selected;
  }

  private static final class Assignment {
    private final CourseworkDeadlineService.Deadline deadline;
    private final double points;
    private final double gradePercentage;
    private final double urgencyScore;
    private final int workMinutes;

    private Assignment( //set the private variables as the given variables in putted
        CourseworkDeadlineService.Deadline deadline,
        double points,
        double gradePercentage,
        double urgencyScore,
        int workMinutes) {
      this.deadline = deadline;
      this.points = points;
      this.gradePercentage = gradePercentage;
      this.urgencyScore = urgencyScore;
      this.workMinutes = workMinutes;
    }

    private double getUrgencyScore() {
      return urgencyScore;
    }
  }

  private static final class TimeRange {
    private final ZonedDateTime start;
    private final ZonedDateTime end;

    private TimeRange(ZonedDateTime start, ZonedDateTime end) {
      this.start = start;
      this.end = end;
    }
  }
}