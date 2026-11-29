#include "MsLoginDialog.h"
#include "Common.h"

#include <QApplication>
#include <QClipboard>
#include <QDesktopServices>
#include <QDialogButtonBox>
#include <QHBoxLayout>
#include <QLabel>
#include <QPushButton>
#include <QUrl>
#include <QVBoxLayout>

MsLoginDialog::MsLoginDialog(const QString& clientId, QWidget* parent)
    : QDialog(parent), m_state(std::make_shared<State>())
{
    setWindowTitle("Sign in with Microsoft");
    setMinimumWidth(460);

    m_info = new QLabel("Requesting a login code from Microsoft…");
    m_info->setWordWrap(true);
    m_code = new QLabel("…");
    m_code->setAlignment(Qt::AlignCenter);
    m_code->setTextInteractionFlags(Qt::TextSelectableByMouse);
    QFont f = m_code->font();
    f.setPointSize(f.pointSize() * 2 + 4);
    f.setBold(true);
    f.setLetterSpacing(QFont::AbsoluteSpacing, 4);
    m_code->setFont(f);
    m_status = new QLabel;
    m_status->setWordWrap(true);

    m_openBtn = new QPushButton("Open login page");
    m_copyBtn = new QPushButton("Copy code");
    m_openBtn->setEnabled(false);
    m_copyBtn->setEnabled(false);
    connect(m_openBtn, &QPushButton::clicked, this, [this] { QDesktopServices::openUrl(QUrl(m_url)); });
    connect(m_copyBtn, &QPushButton::clicked, this, [this] { QApplication::clipboard()->setText(m_code->text()); });

    auto* btns = new QHBoxLayout;
    btns->addWidget(m_openBtn);
    btns->addWidget(m_copyBtn);
    auto* box = new QDialogButtonBox(QDialogButtonBox::Cancel);
    connect(box, &QDialogButtonBox::rejected, this, &QDialog::reject);

    auto* lay = new QVBoxLayout(this);
    lay->addWidget(m_info);
    lay->addSpacing(8);
    lay->addWidget(m_code);
    lay->addLayout(btns);
    lay->addSpacing(8);
    lay->addWidget(m_status);
    lay->addWidget(box);

    m_state->dialog = this;
    auto st = m_state;
    const QString cid = clientId;
    runInBackground([st, cid] {
        auto post = [st](std::function<void(MsLoginDialog*)> fn) {
            runOnMain([st, fn] {
                if (st->dialog)
                    fn(st->dialog);
            });
        };
        QString err;
        MsAuth::DeviceCode dc;
        if (!MsAuth::requestDeviceCode(cid, dc, err)) {
            post([err](MsLoginDialog* d) { d->fail(err); });
            return;
        }
        post([dc](MsLoginDialog* d) { d->showCode(dc); });

        QString access, refresh;
        if (!MsAuth::pollForToken(cid, dc, st->cancel, access, refresh, err)) {
            if (!st->cancel)
                post([err](MsLoginDialog* d) { d->fail(err); });
            return;
        }
        post([](MsLoginDialog* d) { d->setStatus("Signed in to Microsoft. Logging in to Xbox Live and Minecraft…"); });

        Account acc;
        acc.type = "msa";
        acc.refreshToken = refresh;
        if (!MsAuth::loginMinecraft(access, acc, err)) {
            post([err](MsLoginDialog* d) { d->fail(err); });
            return;
        }
        post([acc](MsLoginDialog* d) {
            d->m_account = acc;
            d->accept();
        });
    });
}

MsLoginDialog::~MsLoginDialog()
{
    m_state->cancel = true;
}

void MsLoginDialog::showCode(const MsAuth::DeviceCode& dc)
{
    m_url = dc.verificationUri;
    m_info->setText(QStringLiteral("1. Open <a href=\"%1\">%1</a> in your browser<br>"
                                   "2. Enter the code below and sign in with the Microsoft account that owns Minecraft.<br><br>"
                                   "The code has been copied to your clipboard.")
                        .arg(m_url.toHtmlEscaped()));
    m_info->setOpenExternalLinks(true);
    m_code->setText(dc.userCode);
    m_openBtn->setEnabled(true);
    m_copyBtn->setEnabled(true);
    QApplication::clipboard()->setText(dc.userCode);
    setStatus("Waiting for you to finish signing in…");
    QDesktopServices::openUrl(QUrl(m_url));
}

void MsLoginDialog::setStatus(const QString& text)
{
    m_status->setText(text);
}

void MsLoginDialog::fail(const QString& error)
{
    m_status->setText("<b style='color:#d33'>Login failed:</b> " + error.toHtmlEscaped().replace("\n", "<br>"));
    m_openBtn->setEnabled(false);
    m_copyBtn->setEnabled(false);
}
