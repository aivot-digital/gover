package de.aivot.prosuna.backend.elements.models.elements.layout;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.aivot.prosuna.backend.elements.models.elements.BaseElement;
import de.aivot.prosuna.backend.elements.models.elements.LayoutElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.BaseStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.IntroductionStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SubmitStepElement;
import de.aivot.prosuna.backend.elements.models.elements.steps.SummaryStepElement;
import de.aivot.prosuna.backend.enums.ElementType;
import de.aivot.prosuna.backend.utils.StringUtils;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public class FormLayoutElement extends BaseElement implements LayoutElement<BaseStepElement> {
    private static final List<ElementType> SECTION_ORDER = List.of(
            ElementType.IntroductionStep, ElementType.Step, ElementType.SummaryStep, ElementType.SubmitStep
    );

    private String tabTitle;
    private List<BaseStepElement> children = new LinkedList<>();
    // Keep the validation result of the original input, never a second section list.
    @JsonIgnore
    private boolean sectionOrderCorrected;

    @Nullable
    private String textPostSubmit;
    @Nullable
    private String additionalLogoSrc;
    @Nullable
    private String additionalLogoAlt;
    @Nullable
    private String additionalLogoCaption;

    private String offlineSubmissionText;
    private Boolean offlineSignatureNeeded;

    private String publicTitle;
    private Boolean showOnFormIndexPage = true;

    private Integer managingDepartmentId;
    private Integer responsibleDepartmentId;

    private UUID pdfTemplateKey;

    public FormLayoutElement() {
        super(ElementType.FormLayout);
    }

    @Nonnull
    @Override
    public Map<String, List<String>> validateConfiguration() {
        var errors = super.validateConfiguration();
        if (StringUtils.isNullOrEmpty(publicTitle)) {
            addConfigurationError(errors, "publicTitle", "Geben Sie einen öffentlichen Titel für das Formular an.");
        }
        if (sectionOrderCorrected || !hasOrderedSections()) {
            addConfigurationError(errors, "children", "Platzieren Sie „Allgemeine Informationen“ am Anfang, „Zusammenfassung“ nach den Standardabschnitten und „Abschließende Informationen und Captcha“ am Ende des Formulars.");
        }
        var seen = EnumSet.noneOf(ElementType.class);
        for (var section : getChildren()) {
            if (section.getType() != ElementType.Step && !seen.add(section.getType())) {
                addConfigurationError(errors, "children", "Nur Standardabschnitte dürfen im Formular mehrfach vorkommen.");
                break;
            }
        }
        return errors;
    }

    private boolean hasOrderedSections() {
        int previous = -1;
        for (var section : getChildren()) {
            int position = SECTION_ORDER.indexOf(section.getType());
            if (position < previous) {
                return false;
            }
            previous = position;
        }
        return true;
    }

    /** Imports persist the corrected definition immediately, so no authoring error remains. */
    public boolean acceptSectionOrderCorrection() {
        var corrected = sectionOrderCorrected;
        sectionOrderCorrected = false;
        return corrected;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        FormLayoutElement that = (FormLayoutElement) o;
        return Objects.equals(tabTitle, that.tabTitle) && Objects.equals(children, that.children) &&
                Objects.equals(textPostSubmit, that.textPostSubmit) &&
                Objects.equals(additionalLogoSrc, that.additionalLogoSrc) &&
                Objects.equals(additionalLogoAlt, that.additionalLogoAlt) &&
                Objects.equals(additionalLogoCaption, that.additionalLogoCaption) &&
                Objects.equals(offlineSubmissionText, that.offlineSubmissionText) && Objects.equals(offlineSignatureNeeded, that.offlineSignatureNeeded) &&
                Objects.equals(publicTitle, that.publicTitle) && Objects.equals(showOnFormIndexPage, that.showOnFormIndexPage) &&
                Objects.equals(managingDepartmentId, that.managingDepartmentId) &&
                Objects.equals(responsibleDepartmentId, that.responsibleDepartmentId) &&
                Objects.equals(pdfTemplateKey, that.pdfTemplateKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), tabTitle, children, textPostSubmit, additionalLogoSrc, additionalLogoAlt,
                additionalLogoCaption, offlineSubmissionText, offlineSignatureNeeded, publicTitle,
                showOnFormIndexPage, managingDepartmentId, responsibleDepartmentId, pdfTemplateKey);
    }

    @JsonIgnore
    public String getCleanedPrivacyText() {
        if (getPrivacyText() == null) {
            return null;
        }
        return getPrivacyText().replaceAll("\\{[^}]+}", "");
    }

    @Nullable
    public Integer getRelevantDepartmentId() {
        if (this.getManagingDepartmentId() != null) {
            return this.getManagingDepartmentId();
        }

        if (this.getResponsibleDepartmentId() != null) {
            return this.getResponsibleDepartmentId();
        }

        return null;
    }

    // region Getters & Setters

    public String getTabTitle() {
        return tabTitle;
    }

    public FormLayoutElement setTabTitle(String tabTitle) {
        this.tabTitle = tabTitle;
        return this;
    }

    @Nonnull
    @Override
    public List<BaseStepElement> getChildren() {
        if (children == null) {
            children = new LinkedList<>();
        }
        return children;
    }

    @Nonnull
    @Override
    public FormLayoutElement setChildren(@Nullable List<BaseStepElement> children) {
        this.children = children == null ? new LinkedList<>() : children;
        sectionOrderCorrected = !hasOrderedSections();
        if (sectionOrderCorrected) {
            // Stable sorting preserves the relative order of standard sections and leaves the source untouched.
            this.children = new ArrayList<>(this.children);
            this.children.sort(Comparator.comparingInt(section -> SECTION_ORDER.indexOf(section.getType())));
        }
        return this;
    }

    @JsonIgnore
    public String getPrivacyText() {
        return findChild(c -> c.getType() == ElementType.IntroductionStep)
                .filter(IntroductionStepElement.class::isInstance)
                .map(c -> ((IntroductionStepElement) c).getPrivacyText())
                .orElse(null);
    }

    @Nullable
    public String getTextPostSubmit() {
        return textPostSubmit;
    }

    @Nonnull
    public FormLayoutElement setTextPostSubmit(@Nullable String textPostSubmit) {
        this.textPostSubmit = textPostSubmit;
        return this;
    }

    @Nullable
    public String getAdditionalLogoSrc() {
        return additionalLogoSrc;
    }

    @Nonnull
    public FormLayoutElement setAdditionalLogoSrc(@Nullable String additionalLogoSrc) {
        this.additionalLogoSrc = additionalLogoSrc;
        return this;
    }

    @Nullable
    public String getAdditionalLogoAlt() {
        return additionalLogoAlt;
    }

    @Nonnull
    public FormLayoutElement setAdditionalLogoAlt(@Nullable String additionalLogoAlt) {
        this.additionalLogoAlt = additionalLogoAlt;
        return this;
    }

    @Nullable
    public String getAdditionalLogoCaption() {
        return additionalLogoCaption;
    }

    @Nonnull
    public FormLayoutElement setAdditionalLogoCaption(@Nullable String additionalLogoCaption) {
        this.additionalLogoCaption = additionalLogoCaption;
        return this;
    }

    public String getOfflineSubmissionText() {
        return offlineSubmissionText;
    }

    public FormLayoutElement setOfflineSubmissionText(String offlineSubmissionText) {
        this.offlineSubmissionText = offlineSubmissionText;
        return this;
    }

    public Boolean getOfflineSignatureNeeded() {
        return offlineSignatureNeeded;
    }

    public FormLayoutElement setOfflineSignatureNeeded(Boolean offlineSignatureNeeded) {
        this.offlineSignatureNeeded = offlineSignatureNeeded;
        return this;
    }

    public String getPublicTitle() {
        return publicTitle;
    }

    public FormLayoutElement setPublicTitle(String publicTitle) {
        this.publicTitle = publicTitle;
        return this;
    }

    public Boolean getShowOnFormIndexPage() {
        return showOnFormIndexPage;
    }

    public FormLayoutElement setShowOnFormIndexPage(Boolean showOnFormIndexPage) {
        this.showOnFormIndexPage = showOnFormIndexPage;
        return this;
    }

    public Integer getManagingDepartmentId() {
        return managingDepartmentId;
    }

    public FormLayoutElement setManagingDepartmentId(Integer managingDepartmentId) {
        this.managingDepartmentId = managingDepartmentId;
        return this;
    }

    public Integer getResponsibleDepartmentId() {
        return responsibleDepartmentId;
    }

    public FormLayoutElement setResponsibleDepartmentId(Integer responsibleDepartmentId) {
        this.responsibleDepartmentId = responsibleDepartmentId;
        return this;
    }

    public UUID getPdfTemplateKey() {
        return pdfTemplateKey;
    }

    public FormLayoutElement setPdfTemplateKey(UUID pdfTemplateKey) {
        this.pdfTemplateKey = pdfTemplateKey;
        return this;
    }

    // Compatibility getters keep legacy templates working after step consolidation into children.
    @Nullable
    @JsonIgnore
    public IntroductionStepElement getIntroductionStep() {
        return getStep(IntroductionStepElement.class);
    }

    @Nullable
    @JsonIgnore
    public SummaryStepElement getSummaryStep() {
        return getStep(SummaryStepElement.class);
    }

    @Nullable
    @JsonIgnore
    public SubmitStepElement getSubmitStep() {
        return getStep(SubmitStepElement.class);
    }

    @Nullable
    private <T extends BaseStepElement> T getStep(Class<T> stepClass) {
        return getChildren()
                .stream()
                .filter(stepClass::isInstance)
                .map(stepClass::cast)
                .findFirst()
                .orElse(null);
    }

    // endregion
}
