package org.chthonios.iac.model.rbac;

import java.util.List;

/**
 * Spec for a {@link User} resource, carrying the user's identity attributes and group memberships.
 *
 * @since 1.0.0
 */
public class UserSpec {

    /** The user's display name. */
    private String displayName;
    /** The user's email address. */
    private String email;
    /** The user's job title. */
    private String title;
    /** The user's department. */
    private String department;
    /** The user's division within the organisation. */
    private String division;
    /** The user's company. */
    private String company;
    /** The user's office or physical location. */
    private String location;
    /** The list of groups this user belongs to. */
    private List<String> groups;

    /**
     * Returns the display name.
     *
     * @return the display name string
     */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * Sets the display name.
     *
     * @param displayName the display name to set
     */
    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    /**
     * Returns the email address.
     *
     * @return the email string
     */
    public String getEmail() {
        return email;
    }

    /**
     * Sets the email address.
     *
     * @param email the email string to set
     */
    public void setEmail(String email) {
        this.email = email;
    }

    /**
     * Returns the job title.
     *
     * @return the title string
     */
    public String getTitle() {
        return title;
    }

    /**
     * Sets the job title.
     *
     * @param title the title string to set
     */
    public void setTitle(String title) {
        this.title = title;
    }

    /**
     * Returns the department.
     *
     * @return the department string
     */
    public String getDepartment() {
        return department;
    }

    /**
     * Sets the department.
     *
     * @param department the department string to set
     */
    public void setDepartment(String department) {
        this.department = department;
    }

    /**
     * Returns the division.
     *
     * @return the division string
     */
    public String getDivision() {
        return division;
    }

    /**
     * Sets the division.
     *
     * @param division the division string to set
     */
    public void setDivision(String division) {
        this.division = division;
    }

    /**
     * Returns the company.
     *
     * @return the company string
     */
    public String getCompany() {
        return company;
    }

    /**
     * Sets the company.
     *
     * @param company the company string to set
     */
    public void setCompany(String company) {
        this.company = company;
    }

    /**
     * Returns the office or physical location.
     *
     * @return the location string
     */
    public String getLocation() {
        return location;
    }

    /**
     * Sets the office or physical location.
     *
     * @param location the location string to set
     */
    public void setLocation(String location) {
        this.location = location;
    }

    /**
     * Returns the list of groups this user belongs to.
     *
     * @return the groups list
     */
    public List<String> getGroups() {
        return groups;
    }

    /**
     * Sets the list of groups this user belongs to.
     *
     * @param groups the groups list to set
     */
    public void setGroups(List<String> groups) {
        this.groups = groups;
    }

    /**
     * Default no-arg constructor for deserialisation.
     */
    public UserSpec() {
    }

    /**
     * Constructs a fully-specified {@code UserSpec}.
     *
     * @param displayName the user's display name
     * @param email       the user's email address
     * @param title       the user's job title
     * @param department  the user's department
     * @param division    the user's division
     * @param company     the user's company
     * @param location    the user's office location
     * @param groups      the list of groups the user belongs to
     */
    public UserSpec(String displayName, String email, String title, String department, String division, String company, String location, List<String> groups) {
        this.displayName = displayName;
        this.email = email;
        this.title = title;
        this.department = department;
        this.division = division;
        this.company = company;
        this.location = location;
        this.groups = groups;
    }

    @Override
    public String toString() {
        return "UserSpec{" +
                "displayName='" + displayName + '\'' +
                ", email='" + email + '\'' +
                ", title='" + title + '\'' +
                ", department='" + department + '\'' +
                ", division='" + division + '\'' +
                ", company='" + company + '\'' +
                ", location='" + location + '\'' +
                ", groups=" + groups +
                '}';
    }
}
