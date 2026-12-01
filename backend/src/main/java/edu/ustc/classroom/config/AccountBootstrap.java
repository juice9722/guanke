package edu.ustc.classroom.config;

import edu.ustc.classroom.service.AccountService;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AccountBootstrap implements InitializingBean {
    private final AccountService accounts;
    private final String teacher;
    private final String student;
    public AccountBootstrap(AccountService accounts, @Value("${app.teacher-password}") String teacher,
                            @Value("${app.student-password}") String student) {
        this.accounts = accounts;
        this.teacher = teacher;
        this.student = student;
    }
    @Override
    public void afterPropertiesSet() {
        accounts.bootstrap("teacher", teacher, "TEACHER");
        accounts.bootstrap("student", student, "STUDENT");
    }
}
