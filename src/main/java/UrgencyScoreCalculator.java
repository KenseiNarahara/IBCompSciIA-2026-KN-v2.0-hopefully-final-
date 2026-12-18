import java.time.Duration;
import java.time.LocalDateTime;

public class UrgencyScoreCalculator {

        public static double calculateUrgencyScore(LocalDateTime dueDateTime, LocalDateTime currentDateTime, Double daysUntilDue, Double gradePercentage) {
        LocalDateTime now = currentDateTime != null ? currentDateTime : LocalDateTime.now();
        double days = daysUntilDue != null
                ? daysUntilDue
                : Duration.between(now, dueDateTime).toMillis() / 86_400_000.0; //change milliseocnds to days by dividing by this number
        double timeFactor = days <= 0 ? 1.0 + (Math.abs(days) / 7.0) : 1.0 / (1.0 + days); //thought dividing by 7 would be good because after a week it would be urgency score of 1 added, if two weeks 2 added. Just simple
        double gradeFactor = gradePercentage == null
                ? 0.1
                : Math.max(0.0, Math.min(100.0, gradePercentage)) / 100.0; //calculates what percentage of the total points within quarter is being acquired from completion of the assignment, if the grade percentage is null or not provided, then it just assumes that it is 10%
        
        double timeWeight = 0.65;
        double gradeWeight = 0.35;
                //though the weight of grade is important, getting things in by the due date probably ensures the most points acquired so I chose this ratio
        double rawUrgencyScore = (timeWeight * timeFactor) + (gradeWeight * gradeFactor);

        return Math.round(rawUrgencyScore * 1000.0)/100.0; //rounds the raw urgency score to the tenths place
        //why do this instead of just dividing by 100? because it allows the score to be more precise, and not give a whole number as there are definitely going to be instances where work will have similar urgency scores when round
    }
}

